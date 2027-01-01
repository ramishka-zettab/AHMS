package com.zettab.ahms.pharmacy.dispense;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.billing.ChargeKind;
import com.zettab.ahms.billing.ChargeRequest;
import com.zettab.ahms.billing.ChargeService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.opd.Visit;
import com.zettab.ahms.opd.VisitService;
import com.zettab.ahms.patient.AllergyInput;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.pharmacy.MovementType;
import com.zettab.ahms.pharmacy.Pick;
import com.zettab.ahms.pharmacy.PickedLot;
import com.zettab.ahms.pharmacy.StockLine;
import com.zettab.ahms.pharmacy.StockPosting;
import com.zettab.ahms.pharmacy.StockService;
import com.zettab.ahms.pharmacy.catalogue.CatalogueService;
import com.zettab.ahms.pharmacy.catalogue.DispensingItem;
import com.zettab.ahms.prescription.DispensablePrescription;
import com.zettab.ahms.prescription.PrescriptionService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dispenses a prescription: the record, the stock movements and the charges in one transaction (domain rule 5). A line
 * without enough usable stock waits; the others are given. The caller has checked the permission and the store.
 */
@Service
public class DispensingService {

    static final String COUNTER = "PH";
    private static final String SOURCE_MODULE = "pharmacy";

    private final JdbcTemplate jdbc;
    private final PrescriptionService prescriptions;
    private final PatientRecordService patients;
    private final VisitService visits;
    private final CatalogueService catalogue;
    private final StockService stock;
    private final ChargeService charges;
    private final AuditService audit;
    private final Clock clock;

    DispensingService(JdbcTemplate jdbc, PrescriptionService prescriptions, PatientRecordService patients,
            VisitService visits, CatalogueService catalogue, StockService stock, ChargeService charges,
            AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.prescriptions = prescriptions;
        this.patients = patients;
        this.visits = visits;
        this.catalogue = catalogue;
        this.stock = stock;
        this.charges = charges;
        this.audit = audit;
        this.clock = clock;
    }

    /** Sending the same {@code entryKey} again returns what was dispensed with it. */
    @Transactional
    public DispensingView dispense(long prescriptionId, DispenseRequest request, String userId, String ip) {
        // Locked before the key is looked up, so a retry waits for the attempt it repeats.
        DispensablePrescription rx = prescriptions.lock(prescriptionId);
        Optional<Saved> earlier = byKey(request);
        if (earlier.isPresent()) {
            if (earlier.get().prescriptionId() != prescriptionId) {
                throw new DispensingConflictException("The entry key belongs to another prescription");
            }
            return view(earlier.get().id(), rx);
        }
        rx = prescriptions.lockForDispensing(prescriptionId);
        Set<Integer> given = givenLines(prescriptionId);
        List<DispensablePrescription.Line> pending = rx.lines().stream()
            .filter(line -> !given.contains(line.lineNo())).toList();
        Map<Long, DispensingItem> items = catalogue.dispensingItems(
            pending.stream().map(DispensablePrescription.Line::itemId).distinct().toList());
        Map<DispensablePrescription.Line, List<PickedLot>> picked = pick(pending, items);
        if (picked.isEmpty()) {
            throw new DispensingConflictException("No line has enough usable stock");
        }
        boolean allergyMatch = matchesAllergy(rx.patientId(),
            picked.keySet().stream().map(line -> items.get(line.itemId())).toList());
        if (allergyMatch && !request.checkedWithPrescriber()) {
            throw new InvalidInputException(List.of(FieldIssue.of("checkedWithPrescriber", "AllergyMatch")));
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        long id = jdbc.queryForObject("INSERT INTO pharmacy.dispensing (entry_key, prescription_id, event_at, "
                + "dispensed_by, allergy_confirmed_by, allergy_confirmed_at) VALUES (?, ?, ?, ?, ?, ?) RETURNING id",
            Long.class, request.entryKey(), prescriptionId, Timestamp.from(now), userId,
            allergyMatch ? userId : null, allergyMatch ? Timestamp.from(now) : null);
        move(id, rx, picked, items, request, userId);
        charge(id, rx, picked.keySet().stream().toList(), items, userId);
        int waiting = pending.size() - picked.size();
        prescriptions.markDispensed(prescriptionId, waiting == 0);
        audit.record(new AuditEvent(userId, null, ip, "PRESCRIPTION_DISPENSED", "prescription",
            String.valueOf(prescriptionId), null, null, Map.of("rxNo", rx.rxNo(), "dispensingId", String.valueOf(id),
                "lines", String.valueOf(picked.size()), "waiting", String.valueOf(waiting))));
        return view(id, prescriptions.lock(prescriptionId));
    }

    /** The lots of each line that usable stock covers, earliest expiry first; a line it does not cover is left out. */
    private Map<DispensablePrescription.Line, List<PickedLot>> pick(List<DispensablePrescription.Line> lines,
            Map<Long, DispensingItem> items) {
        Map<DispensablePrescription.Line, List<PickedLot>> picked = new LinkedHashMap<>();
        Map<Long, BigDecimal> taken = new HashMap<>();
        for (DispensablePrescription.Line line : lines) {
            BigDecimal before = taken.getOrDefault(line.itemId(), BigDecimal.ZERO);
            BigDecimal wanted = before.add(line.baseQty()).stripTrailingZeros();
            Pick pick = stock.pick(line.itemId(), COUNTER, wanted, items.get(line.itemId()).baseUnit());
            if (pick.shortfall().signum() > 0) {
                continue;
            }
            // The first part of what was picked is already promised to earlier lines of the same medicine.
            List<PickedLot> mine = new ArrayList<>();
            BigDecimal skip = before;
            for (PickedLot lot : pick.lots()) {
                BigDecimal used = lot.qty().min(skip);
                skip = skip.subtract(used);
                BigDecimal rest = lot.qty().subtract(used);
                if (rest.signum() > 0) {
                    mine.add(new PickedLot(lot.lotId(), lot.lotNo(), lot.expiryDate(), rest, lot.nearExpiry()));
                }
            }
            picked.put(line, mine);
            taken.put(line.itemId(), before.add(line.baseQty()));
        }
        return picked;
    }

    private boolean matchesAllergy(long patientId, List<DispensingItem> items) {
        List<String> substances = patients.briefs(List.of(patientId)).get(patientId).allergies().stream()
            .map(AllergyInput::substance).toList();
        return items.stream().anyMatch(item -> !AllergyMatch.matching(substances, item.names()).isEmpty());
    }

    private void move(long id, DispensablePrescription rx,
            Map<DispensablePrescription.Line, List<PickedLot>> picked, Map<Long, DispensingItem> items,
            DispenseRequest request, String userId) {
        List<StockLine> movements = new ArrayList<>();
        picked.forEach((line, lots) -> lots.forEach(lot -> {
            jdbc.update("INSERT INTO pharmacy.dispensing_line (dispensing_id, prescription_id, line_no, lot_id, qty) "
                + "VALUES (?, ?, ?, ?, ?)", id, rx.id(), line.lineNo(), lot.lotId(), lot.qty());
            movements.add(StockLine.ofLot(MovementType.DISPENSE, lot.lotId(), lot.qty().negate(),
                items.get(line.itemId()).baseUnit()));
        }));
        stock.post(new StockPosting("dispense-" + request.entryKey(), "DISPENSE", String.valueOf(id), userId, null,
            movements));
    }

    /** One charge a line, priced for the quantity in the medicine's current dispensing unit. */
    private void charge(long id, DispensablePrescription rx, List<DispensablePrescription.Line> lines,
            Map<Long, DispensingItem> items, String userId) {
        Visit visit = visits.get(rx.visitId()).orElseThrow();
        if (!charges.isCharged(visit.visitType(), ChargeKind.PHARMACY)) {
            return;
        }
        LocalDate today = LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
        for (DispensablePrescription.Line line : lines) {
            DispensingItem item = items.get(line.itemId());
            BigDecimal qty;
            try {
                qty = line.baseQty().divide(item.dispensedFactor(), 3, RoundingMode.UNNECESSARY);
            } catch (ArithmeticException e) {
                throw new InvalidInputException(List.of(FieldIssue.of("lines", "Digits")));
            }
            charges.emitMedicine(new ChargeRequest(rx.patientId(), visit.id(), null, visit.visitType(), SOURCE_MODULE,
                String.valueOf(id), "dispense-" + id + "-" + line.lineNo(), ChargeKind.PHARMACY, item.nameEn(), qty,
                line.itemId(), today, false, userId));
        }
    }

    private Optional<Saved> byKey(DispenseRequest request) {
        return jdbc.query("SELECT id, prescription_id FROM pharmacy.dispensing WHERE entry_key = ?",
            (rs, i) -> new Saved(rs.getLong("id"), rs.getLong("prescription_id")), request.entryKey())
            .stream().findFirst();
    }

    private Set<Integer> givenLines(long prescriptionId) {
        return jdbc.queryForList("SELECT DISTINCT line_no FROM pharmacy.dispensing_line WHERE prescription_id = ?",
            Integer.class, prescriptionId).stream().collect(Collectors.toSet());
    }

    private DispensingView view(long id, DispensablePrescription rx) {
        Map<Integer, List<DispensingView.Lot>> lots = new LinkedHashMap<>();
        jdbc.query("SELECT d.line_no, d.lot_id, l.lot_no, l.expiry_date, d.qty FROM pharmacy.dispensing_line d "
                + "JOIN pharmacy.lot l ON l.id = d.lot_id WHERE d.dispensing_id = ? "
                + "ORDER BY d.line_no, l.expiry_date, l.id",
            row -> {
                lots.computeIfAbsent(row.getInt("line_no"), line -> new ArrayList<>()).add(new DispensingView.Lot(
                    row.getLong("lot_id"), row.getString("lot_no"), row.getObject("expiry_date", LocalDate.class),
                    row.getBigDecimal("qty")));
            }, id);
        Set<Integer> given = givenLines(rx.id());
        return new DispensingView(id, rx.status(),
            lots.entrySet().stream().map(e -> new DispensingView.Line(e.getKey(), e.getValue())).toList(),
            rx.lines().stream().map(DispensablePrescription.Line::lineNo).filter(line -> !given.contains(line))
                .toList());
    }

    private record Saved(long id, long prescriptionId) {
    }
}
