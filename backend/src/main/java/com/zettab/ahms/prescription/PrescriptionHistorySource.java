package com.zettab.ahms.prescription;

import com.zettab.ahms.opd.DoctorProfileService;
import com.zettab.ahms.opd.DoctorProfileView;
import com.zettab.ahms.patient.history.HistoryEvent;
import com.zettab.ahms.patient.history.HistoryEventType;
import com.zettab.ahms.patient.history.PatientHistorySource;
import com.zettab.ahms.pharmacy.catalogue.CatalogueService;
import com.zettab.ahms.pharmacy.catalogue.PrescribableItem;
import com.zettab.ahms.refdata.RefItem;
import com.zettab.ahms.refdata.RefLabels;
import com.zettab.ahms.refdata.ReferenceDataService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The patient's paper prescriptions in the clinical history. The lines of one are numbered keys ({@code medicine1},
 * {@code dose1}, ...), which the screen joins into one row per medicine. One sent back or entered in error is shown, and says so.
 */
@Component
class PrescriptionHistorySource implements PatientHistorySource {

    private final JdbcTemplate jdbc;
    private final DoctorProfileService doctors;
    private final CatalogueService catalogue;
    private final ReferenceDataService referenceData;

    PrescriptionHistorySource(JdbcTemplate jdbc, DoctorProfileService doctors, CatalogueService catalogue,
            ReferenceDataService referenceData) {
        this.jdbc = jdbc;
        this.doctors = doctors;
        this.catalogue = catalogue;
        this.referenceData = referenceData;
    }

    @Override
    public Set<HistoryEventType> types() {
        return Set.of(HistoryEventType.PRESCRIPTION);
    }

    @Override
    public List<HistoryEvent> events(long patientId) {
        Map<Long, List<Line>> lines = jdbc.query("SELECT l.prescription_id, l.line_no, l.item_id, l.dose, "
                + "l.frequency_code, l.when_code, l.days, l.qty, l.unit_code FROM clinical.prescription_line l "
                + "JOIN clinical.prescription p ON p.id = l.prescription_id WHERE p.patient_id = ? "
                + "ORDER BY l.prescription_id, l.line_no",
            (rs, i) -> new Line(rs.getLong("prescription_id"), rs.getInt("line_no"), rs.getLong("item_id"),
                rs.getString("dose"), rs.getString("frequency_code"), rs.getString("when_code"), rs.getInt("days"),
                rs.getBigDecimal("qty"), rs.getString("unit_code")),
            patientId).stream().collect(Collectors.groupingBy(Line::prescriptionId));
        Map<Long, PrescribableItem> medicines = catalogue.medicines(
            lines.values().stream().flatMap(List::stream).map(Line::itemId).distinct().toList());
        Map<Long, String> names = doctors.list().stream()
            .collect(Collectors.toMap(DoctorProfileView::id, DoctorProfileView::name));
        Map<String, RefLabels> frequencies = labels("medicine_frequency");
        Map<String, RefLabels> whens = labels("medicine_when");
        Map<String, RefLabels> units = labels("stock_unit");
        return jdbc.query("SELECT id, rx_no, paper_no, doctor_id, status, error_reason, event_at "
            + "FROM clinical.prescription WHERE patient_id = ?", (rs, i) -> {
                long id = rs.getLong("id");
                Map<String, String> details = new LinkedHashMap<>();
                details.put("doctorName", names.get(rs.getLong("doctor_id")));
                details.put("rxNo", rs.getString("rx_no"));
                String status = rs.getString("status");
                if (status.equals("SENT_BACK") || status.equals("ENTERED_IN_ERROR")) {
                    details.put("prescriptionState", status);
                }
                if (status.equals("ENTERED_IN_ERROR")) {
                    details.put("errorReason", rs.getString("error_reason"));
                }
                for (Line line : lines.getOrDefault(id, List.of())) {
                    int n = line.lineNo();
                    details.put("medicine" + n, medicines.get(line.itemId()).nameEn());
                    details.put("dose" + n, line.dose());
                    named(details, "frequency" + n, frequencies, line.frequencyCode());
                    named(details, "when" + n, whens, line.whenCode());
                    details.put("days" + n, String.valueOf(line.days()));
                    details.put("qty" + n, line.qty().stripTrailingZeros().toPlainString());
                    named(details, "unit" + n, units, line.unit());
                }
                String paperNo = rs.getString("paper_no");
                Instant at = rs.getTimestamp("event_at").toInstant();
                return new HistoryEvent(HistoryEventType.PRESCRIPTION, at,
                    paperNo != null ? paperNo : rs.getString("rx_no"), id, details);
            }, patientId);
    }

    /** Every label of the list: a prescription may hold a code that has since been retired. */
    private Map<String, RefLabels> labels(String list) {
        return referenceData.find(list).stream().flatMap(l -> l.items().stream())
            .collect(Collectors.toMap(RefItem::code, RefItem::labels));
    }

    /** The English label under {@code key}, and the others under {@code keySi} and {@code keyTa} when supplied. */
    private static void named(Map<String, String> details, String key, Map<String, RefLabels> labels, String code) {
        RefLabels label = code == null ? null : labels.get(code);
        details.put(key, label == null ? code : label.en());
        if (label != null) {
            details.put(key + "Si", label.si());
            details.put(key + "Ta", label.ta());
        }
    }

    private record Line(long prescriptionId, int lineNo, long itemId, String dose, String frequencyCode,
            String whenCode, int days, BigDecimal qty, String unit) {
    }
}
