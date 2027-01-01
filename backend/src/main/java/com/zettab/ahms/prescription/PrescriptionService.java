package com.zettab.ahms.prescription;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.opd.DoctorProfileService;
import com.zettab.ahms.opd.DoctorProfileView;
import com.zettab.ahms.opd.Visit;
import com.zettab.ahms.opd.VisitRow;
import com.zettab.ahms.opd.VisitService;
import com.zettab.ahms.opd.WalkInService;
import com.zettab.ahms.patient.PatientName;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.patient.PatientRegistrationService;
import com.zettab.ahms.pharmacy.catalogue.CatalogueService;
import com.zettab.ahms.pharmacy.catalogue.DispensingItem;
import com.zettab.ahms.pharmacy.catalogue.PrescribableItem;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import com.zettab.ahms.sync.ChangeContext;
import com.zettab.ahms.sync.ChangeRejectedException;
import com.zettab.ahms.sync.TempNumbers;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Saves a typed and checked paper prescription, lists those waiting to be dispensed and marks a wrong one "entered in
 * error". A saved prescription is never edited. Audit rows carry ids, numbers and counts, never doses or reasons.
 */
@Service
public class PrescriptionService {

    static final String DOC_TYPE = "RX";
    private static final String ENTITY = "prescription";
    private static final String EXTERNAL_WHEN = "EXTERNAL_ONLY";
    private static final int LOOKUP_VISITS = 5;
    /** Decimals of a stock quantity in its base unit ({@code numeric(12,3)}). */
    private static final int STOCK_DECIMALS = 3;
    /** Waiting to be dispensed, wholly or in part. */
    private static final String WAITING = "status IN ('CHECKED', 'PART_DISPENSED')";
    private static final String HEADER = "SELECT id, rx_no, paper_no, patient_id, doctor_id, event_at, status, "
        + "error_reason, EXISTS (SELECT 1 FROM clinical.prescription_photo f WHERE f.prescription_id = p.id) "
        + "AS has_photo FROM clinical.prescription p";

    private final JdbcTemplate jdbc;
    private final VisitService visits;
    private final WalkInService walkIns;
    private final DoctorProfileService doctors;
    private final PatientRecordService patients;
    private final CatalogueService catalogue;
    private final ReferenceDataService referenceData;
    private final NumberSequenceService numbers;
    private final TempNumbers tempNumbers;
    private final AuditService audit;
    private final Clock clock;

    PrescriptionService(JdbcTemplate jdbc, VisitService visits, WalkInService walkIns, DoctorProfileService doctors,
            PatientRecordService patients, CatalogueService catalogue, ReferenceDataService referenceData,
            NumberSequenceService numbers, TempNumbers tempNumbers, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.visits = visits;
        this.walkIns = walkIns;
        this.doctors = doctors;
        this.patients = patients;
        this.catalogue = catalogue;
        this.referenceData = referenceData;
        this.numbers = numbers;
        this.tempNumbers = tempNumbers;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public EntryData entryData() {
        LocalDate today = today();
        List<VisitRow> todays = walkIns.today().visits();
        Set<Long> seenToday = todays.stream().map(VisitRow::doctorId).collect(Collectors.toSet());
        return new EntryData(today,
            todays.stream().map(v -> new EntryData.Visit(v.visitId(), v.visitNo(), v.tokenNo(), v.pid(),
                v.patientName(), v.doctorId())).toList(),
            // An inactive doctor who saw someone today can still be on that patient's paper.
            doctors.list().stream().filter(d -> d.active() || seenToday.contains(d.id()))
                .map(d -> new EntryData.Doctor(d.id(), d.name(), d.title())).toList(),
            catalogue.prescribable(),
            jdbc.queryForList("SELECT paper_no FROM clinical.prescription WHERE status <> 'ENTERED_IN_ERROR' "
                + "AND paper_no IS NOT NULL AND event_at >= ? ORDER BY paper_no", String.class,
                Timestamp.from(today.atStartOfDay(NumberSequenceService.HOSPITAL_ZONE).toInstant())));
    }

    /** The patient with exactly this number and their latest visits, for a paper brought on a later day. */
    @Transactional
    public VisitLookup lookup(String pid, String userId, String ip) {
        long patient = patients.idOfPid(pid.strip())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        PatientName name = patients.names(List.of(patient)).get(patient);
        audit.record(new AuditEvent(userId, null, ip, "PATIENT_RECORD_VIEWED", "patient", String.valueOf(patient),
            null, null, Map.of("view", "prescription-lookup", "pid", name.pid())));
        return new VisitLookup(name.pid(), name.name(), visits.latestOf(patient, LOOKUP_VISITS).stream()
            .map(v -> new VisitLookup.Visit(v.id(), v.visitNo(), v.visitDate(), v.doctorId())).toList());
    }

    @Transactional
    public Saved enter(PrescriptionRequest request, AhmsPrincipal principal, String ip) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return save(request, principal, null, ip, now, now);
    }

    /**
     * A prescription typed on a computer while offline. The patient is named by number, which may still be a
     * temporary one, and the visit may be unknown to the computer: then it is the one with that doctor on the day the
     * prescription was checked.
     *
     * @throws ChangeRejectedException {@code UNKNOWN_PATIENT}, {@code VISIT_NOT_FOUND}, {@code PAPER_NUMBER_USED} or
     *                                 {@code TEMP_NUMBER_REUSED}
     */
    @Transactional
    Saved enterOffline(PrescriptionRequest request, String pid, String tempNumber, ChangeContext ctx) {
        requireMayEnter(ctx.principal());
        Saved saved = byEntryKey(request).orElseGet(() -> {
            try {
                return save(request.atVisit(offlineVisit(request, pid, ctx)), ctx.principal(), ctx.deviceId(),
                    ctx.ipAddress(), ctx.eventAt(), ctx.enteredAt());
            } catch (DuplicatePaperNumberException e) {
                throw new ChangeRejectedException("PAPER_NUMBER_USED");
            }
        });
        tempNumbers.map(ctx.deviceId(), DOC_TYPE, tempNumber, saved.rxNo(), ctx.principal().userId(),
            ctx.ipAddress());
        return saved;
    }

    private long offlineVisit(PrescriptionRequest request, String pid, ChangeContext ctx) {
        // Only a registration's temporary number has this prefix; a permanent number is left as it is.
        String permanent = pid.startsWith("TMP-")
            ? tempNumbers.permanentOf(ctx.deviceId(), PatientRegistrationService.PATIENT_DOC_TYPE, pid)
                .orElse(pid)
            : pid;
        long patient = patients.idOfPid(permanent)
            .orElseThrow(() -> new ChangeRejectedException("UNKNOWN_PATIENT"));
        Optional<Visit> visit = request.visitId() != null
            ? visits.get(request.visitId()).filter(v -> v.patientId() == patient)
            : visits.on(patient, LocalDate.ofInstant(ctx.eventAt(), NumberSequenceService.HOSPITAL_ZONE)).stream()
                .filter(v -> v.doctorId() == request.doctorId()).findFirst();
        return visit.orElseThrow(() -> new ChangeRejectedException("VISIT_NOT_FOUND")).id();
    }

    /**
     * Saves a prescription that is already checked. Sending the same {@code entryKey} again returns what was saved.
     *
     * @param eventAt   when the pharmacist checked it
     * @param enteredAt when it was typed
     * @throws InvalidInputException         something in it is unusable
     * @throws DuplicatePaperNumberException another prescription holds the paper number
     */
    private Saved save(PrescriptionRequest request, AhmsPrincipal principal, String deviceId, String ip,
            Instant eventAt, Instant enteredAt) {
        requireMayEnter(principal);
        Optional<Saved> existing = byEntryKey(request);
        if (existing.isPresent()) {
            return existing.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        Visit visit = null;
        if (request.visitId() == null) {
            issues.add(FieldIssue.of("visitId", "NotNull"));
        } else {
            visit = visits.get(request.visitId()).orElse(null);
            if (visit == null) {
                issues.add(FieldIssue.of("visitId", "Unknown"));
            }
        }
        if (doctors.list().stream().map(DoctorProfileView::id).noneMatch(id -> id.equals(request.doctorId()))) {
            issues.add(FieldIssue.of("doctorId", "Unknown"));
        }
        String paperNo = paperNo(request, issues);
        Map<Long, PrescribableItem> medicines = catalogue.medicines(
            request.lines().stream().map(PrescriptionRequest.Line::itemId).distinct().toList());
        Map<Long, DispensingItem> units = catalogue.dispensingItems(List.copyOf(medicines.keySet()));
        Set<String> frequencies = codes("medicine_frequency");
        Set<String> whens = codes("medicine_when");
        for (int i = 0; i < request.lines().size(); i++) {
            PrescriptionRequest.Line line = request.lines().get(i);
            if (!medicines.containsKey(line.itemId())) {
                issues.add(FieldIssue.of("lines[" + i + "].itemId", "Unknown"));
            } else if (line.qty().multiply(units.get(line.itemId()).dispensedFactor()).stripTrailingZeros()
                    .scale() > STOCK_DECIMALS) {
                issues.add(FieldIssue.of("lines[" + i + "].qty", "Digits"));
            }
            if (blankToNull(line.frequencyCode()) != null && !frequencies.contains(line.frequencyCode())) {
                issues.add(FieldIssue.of("lines[" + i + "].frequencyCode", "Unknown"));
            }
            if (blankToNull(line.whenCode()) != null && !whens.contains(line.whenCode())) {
                issues.add(FieldIssue.of("lines[" + i + "].whenCode", "Unknown"));
            }
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        return insert(request, visit, paperNo, medicines, principal.userId(), deviceId, ip, eventAt, enteredAt);
    }

    /** What is saved is already checked, so entering needs both grants in full. */
    private static void requireMayEnter(AhmsPrincipal principal) {
        PrescriptionController.requireFull(principal, PrescriptionController.ENTER);
        PrescriptionController.requireFull(principal, PrescriptionController.VERIFY);
    }

    private Saved insert(PrescriptionRequest request, Visit visit, String paperNo,
            Map<Long, PrescribableItem> medicines, String userId, String deviceId, String ip, Instant eventAt,
            Instant enteredAt) {
        String rxNo = numbers.next(DOC_TYPE);
        // Nothing is inserted when the key or the paper number is taken, also by a transaction still running.
        List<Long> inserted = jdbc.queryForList("INSERT INTO clinical.prescription (entry_key, rx_no, paper_no, "
                + "patient_id, visit_id, doctor_id, event_at, entered_at, entered_by, checked_at, checked_by) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING RETURNING id", Long.class,
            request.entryKey(), rxNo, paperNo, visit.patientId(), visit.id(), request.doctorId(),
            Timestamp.from(eventAt), Timestamp.from(enteredAt), userId, Timestamp.from(eventAt), userId);
        if (inserted.isEmpty()) {
            return byEntryKey(request).orElseThrow(DuplicatePaperNumberException::new);
        }
        long id = inserted.getFirst();
        for (int i = 0; i < request.lines().size(); i++) {
            PrescriptionRequest.Line line = request.lines().get(i);
            PrescribableItem medicine = medicines.get(line.itemId());
            boolean external = medicine.externalOnly() || EXTERNAL_WHEN.equals(line.whenCode());
            jdbc.update("INSERT INTO clinical.prescription_line (prescription_id, line_no, item_id, dose, "
                + "frequency_code, when_code, route, days, qty, unit_code) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, i + 1, line.itemId(), line.dose().strip(), blankToNull(line.frequencyCode()),
                blankToNull(line.whenCode()), external ? "EXTERNAL" : "ORAL", line.days().intValueExact(), line.qty(),
                medicine.unit());
        }
        audit.record(new AuditEvent(userId, deviceId, ip, "PRESCRIPTION_ENTERED", ENTITY, String.valueOf(id), null,
            null, Map.of("rxNo", rxNo, "visitId", String.valueOf(visit.id()), "lines",
                String.valueOf(request.lines().size()))));
        return new Saved(id, rxNo, paperNo);
    }

    @Transactional(readOnly = true)
    public PageResult<QueuedPrescription> queue(PageQuery page) {
        Long total = jdbc.queryForObject("SELECT count(*) FROM clinical.prescription WHERE " + WAITING,
            Long.class);
        List<Header> rows = jdbc.query(HEADER + " WHERE " + WAITING + " ORDER BY event_at, id LIMIT ? OFFSET ?",
            PrescriptionService::header, page.size(), (long) page.page() * page.size());
        return PageResult.of(queued(rows), page, total == null ? 0 : total);
    }

    @Transactional
    public PrescriptionView view(long id, String userId, String ip) {
        Header header = jdbc.query(HEADER + " WHERE id = ?", PrescriptionService::header, id).stream().findFirst()
            .orElseThrow(PrescriptionNotFoundException::new);
        List<LineRow> rows = jdbc.query("SELECT line_no, item_id, dose, frequency_code, when_code, route, days, qty, "
                + "unit_code FROM clinical.prescription_line WHERE prescription_id = ? ORDER BY line_no",
            (rs, i) -> new LineRow(rs.getInt("line_no"), rs.getLong("item_id"), rs.getString("dose"),
                rs.getString("frequency_code"), rs.getString("when_code"), rs.getString("route"), rs.getInt("days"),
                rs.getBigDecimal("qty"), rs.getString("unit_code")), id);
        Map<Long, PrescribableItem> medicines = catalogue.medicines(rows.stream().map(LineRow::itemId).toList());
        List<PrescriptionView.Line> lines = rows.stream().map(r -> {
            PrescribableItem medicine = medicines.get(r.itemId());
            return new PrescriptionView.Line(r.lineNo(), r.itemId(), medicine.code(), medicine.nameEn(),
                medicine.nameSi(), medicine.nameTa(), r.dose(), r.frequencyCode(), r.whenCode(), r.route(), r.days(),
                r.qty(), r.unit());
        }).toList();
        audit.record(new AuditEvent(userId, null, ip, "PRESCRIPTION_VIEWED", ENTITY, String.valueOf(id), null, null,
            Map.of("rxNo", header.rxNo())));
        return new PrescriptionView(queued(List.of(header)).getFirst(), header.status(), header.errorReason(), lines);
    }

    /** Keeps the record and frees its paper number. */
    @Transactional
    public void enteredInError(long id, String reason, String userId, String ip) {
        Header header = jdbc.query(HEADER + " WHERE id = ? FOR UPDATE", PrescriptionService::header, id).stream()
            .findFirst().orElseThrow(PrescriptionNotFoundException::new);
        if (!header.status().equals("CHECKED") && !header.status().equals("SENT_BACK")) {
            throw new PrescriptionConflictException(
                "Only a prescription with nothing dispensed can be marked entered in error");
        }
        jdbc.update("UPDATE clinical.prescription SET status = 'ENTERED_IN_ERROR', error_reason = ?, error_at = ?, "
            + "error_by = ?, lock_version = lock_version + 1 WHERE id = ?", reason.strip(),
            Timestamp.from(clock.instant()), userId, id);
        Integer lines = jdbc.queryForObject(
            "SELECT count(*) FROM clinical.prescription_line WHERE prescription_id = ?", Integer.class, id);
        audit.record(new AuditEvent(userId, null, ip, "PRESCRIPTION_ENTERED_IN_ERROR", ENTITY, String.valueOf(id),
            null, null, Map.of("rxNo", header.rxNo(), "lines", String.valueOf(lines))));
    }

    /** Locks the prescription, whatever its status, until the caller's transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public DispensablePrescription lock(long id) {
        DispensablePrescription header = jdbc.query("SELECT rx_no, patient_id, visit_id, status FROM "
                + "clinical.prescription WHERE id = ? FOR UPDATE",
            (rs, i) -> new DispensablePrescription(id, rs.getString("rx_no"), rs.getLong("patient_id"),
                rs.getLong("visit_id"), rs.getString("status"), List.of()), id).stream().findFirst()
            .orElseThrow(PrescriptionNotFoundException::new);
        return new DispensablePrescription(id, header.rxNo(), header.patientId(), header.visitId(), header.status(),
            jdbc.query("SELECT line_no, item_id, qty, unit_code, qty * factor_to_base AS base_qty FROM "
                    + "clinical.prescription_line WHERE prescription_id = ? ORDER BY line_no",
                (rs, i) -> new DispensablePrescription.Line(rs.getInt("line_no"), rs.getLong("item_id"),
                    rs.getBigDecimal("qty"), rs.getString("unit_code"), rs.getBigDecimal("base_qty")), id));
    }

    /** {@link #lock} for a prescription that must be waiting, so two dispensings cannot run side by side. */
    @Transactional(propagation = Propagation.MANDATORY)
    public DispensablePrescription lockForDispensing(long id) {
        DispensablePrescription locked = lock(id);
        if (!locked.status().equals("CHECKED") && !locked.status().equals("PART_DISPENSED")) {
            throw new PrescriptionConflictException("This prescription is not waiting to be dispensed");
        }
        return locked;
    }

    /** Moves a prescription locked by {@link #lockForDispensing} on; {@code complete} when no line is left. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markDispensed(long id, boolean complete) {
        jdbc.update("UPDATE clinical.prescription SET status = ?, lock_version = lock_version + 1 WHERE id = ?",
            complete ? "DISPENSED" : "PART_DISPENSED", id);
    }

    /** Returns a prescription with nothing dispensed to the person who typed it, with a reason from the list. */
    @Transactional
    public void sendBack(long id, String reasonCode, String userId, String ip) {
        Header header = jdbc.query(HEADER + " WHERE id = ? FOR UPDATE", PrescriptionService::header, id).stream()
            .findFirst().orElseThrow(PrescriptionNotFoundException::new);
        if (!header.status().equals("CHECKED")) {
            throw new PrescriptionConflictException("Only a prescription with nothing dispensed can be sent back");
        }
        // Online only, so a retired reason is refused, unlike the codes an offline computer may still send.
        if (referenceData.find("prescription_send_back_reason").stream().flatMap(l -> l.items().stream())
                .noneMatch(item -> item.active() && item.code().equals(reasonCode))) {
            throw new InvalidInputException(List.of(FieldIssue.of("reasonCode", "Unknown")));
        }
        jdbc.update("UPDATE clinical.prescription SET status = 'SENT_BACK', send_back_reason_code = ?, "
                + "sent_back_at = ?, sent_back_by = ?, lock_version = lock_version + 1 WHERE id = ?", reasonCode,
            Timestamp.from(clock.instant()), userId, id);
        audit.record(new AuditEvent(userId, null, ip, "PRESCRIPTION_SENT_BACK", ENTITY, String.valueOf(id), null,
            null, Map.of("rxNo", header.rxNo())));
    }

    private List<QueuedPrescription> queued(List<Header> rows) {
        Map<Long, PatientName> names = patients.names(rows.stream().map(Header::patientId).distinct().toList());
        Map<Long, String> doctorNames = doctors.list().stream()
            .collect(Collectors.toMap(DoctorProfileView::id, DoctorProfileView::name));
        Map<String, String> temporary = tempNumbers.temporaryOf(DOC_TYPE, rows.stream().map(Header::rxNo).toList());
        return rows.stream().map(r -> new QueuedPrescription(r.id(), r.rxNo(), temporary.get(r.rxNo()), r.paperNo(),
            names.get(r.patientId()).pid(), names.get(r.patientId()).name(), r.doctorId(),
            doctorNames.get(r.doctorId()), r.eventAt(), r.hasPhoto())).toList();
    }

    private Optional<Saved> byEntryKey(PrescriptionRequest request) {
        return jdbc.query("SELECT id, rx_no, paper_no FROM clinical.prescription WHERE entry_key = ?",
            (rs, i) -> new Saved(rs.getLong("id"), rs.getString("rx_no"), rs.getString("paper_no")),
            request.entryKey()).stream().findFirst();
    }

    /** The number to store, or null when the paper has none; problems are added to {@code issues}. */
    private static String paperNo(PrescriptionRequest request, List<FieldIssue> issues) {
        String typed = blankToNull(request.paperNo());
        if (Boolean.TRUE.equals(request.noPaperNumber())) {
            if (typed != null) {
                issues.add(FieldIssue.of("paperNo", "invalid"));
            }
            return null;
        }
        if (typed == null) {
            issues.add(FieldIssue.of("paperNo", "NotBlank"));
            return null;
        }
        Optional<String> normalised = PaperNumber.normalise(typed);
        if (normalised.isEmpty()) {
            issues.add(FieldIssue.of("paperNo", "invalid"));
        }
        return normalised.orElse(null);
    }

    /** Every code of the list: a retired one may still come from a computer that was offline. */
    private Set<String> codes(String list) {
        return referenceData.find(list).stream().flatMap(l -> l.items().stream()).map(item -> item.code())
            .collect(Collectors.toSet());
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
    }

    private static Header header(ResultSet rs, int row) throws SQLException {
        return new Header(rs.getLong("id"), rs.getString("rx_no"), rs.getString("paper_no"), rs.getLong("patient_id"),
            rs.getLong("doctor_id"), rs.getTimestamp("event_at").toInstant(), rs.getString("status"),
            rs.getString("error_reason"), rs.getBoolean("has_photo"));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private record Header(long id, String rxNo, String paperNo, long patientId, long doctorId, Instant eventAt,
            String status, String errorReason, boolean hasPhoto) {
    }

    private record LineRow(int lineNo, long itemId, String dose, String frequencyCode, String whenCode, String route,
            int days, java.math.BigDecimal qty, String unit) {
    }
}
