package com.zettab.ahms.prescription;

import com.zettab.ahms.opd.DoctorProfileService;
import com.zettab.ahms.opd.DoctorProfileView;
import com.zettab.ahms.patient.history.HistoryEvent;
import com.zettab.ahms.patient.history.HistoryEventType;
import com.zettab.ahms.patient.history.PatientHistorySource;
import com.zettab.ahms.pharmacy.catalogue.CatalogueService;
import com.zettab.ahms.pharmacy.catalogue.PrescribableItem;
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
 * {@code dose1}, ...), so that the screen can name the frequency and timing codes. One entered in error is shown, and
 * says so.
 */
@Component
class PrescriptionHistorySource implements PatientHistorySource {

    private final JdbcTemplate jdbc;
    private final DoctorProfileService doctors;
    private final CatalogueService catalogue;

    PrescriptionHistorySource(JdbcTemplate jdbc, DoctorProfileService doctors, CatalogueService catalogue) {
        this.jdbc = jdbc;
        this.doctors = doctors;
        this.catalogue = catalogue;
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
        return jdbc.query("SELECT id, rx_no, paper_no, doctor_id, status, error_reason, event_at "
            + "FROM clinical.prescription WHERE patient_id = ?", (rs, i) -> {
                long id = rs.getLong("id");
                Map<String, String> details = new LinkedHashMap<>();
                details.put("doctorName", names.get(rs.getLong("doctor_id")));
                details.put("rxNo", rs.getString("rx_no"));
                if (rs.getString("status").equals("ENTERED_IN_ERROR")) {
                    details.put("prescriptionState", rs.getString("status"));
                    details.put("errorReason", rs.getString("error_reason"));
                }
                for (Line line : lines.getOrDefault(id, List.of())) {
                    int n = line.lineNo();
                    details.put("medicine" + n, medicines.get(line.itemId()).nameEn());
                    details.put("dose" + n, line.dose());
                    details.put("frequency" + n, line.frequencyCode());
                    details.put("when" + n, line.whenCode());
                    details.put("days" + n, String.valueOf(line.days()));
                    details.put("qty" + n, line.qty().stripTrailingZeros().toPlainString());
                    details.put("unit" + n, line.unit());
                }
                String paperNo = rs.getString("paper_no");
                Instant at = rs.getTimestamp("event_at").toInstant();
                return new HistoryEvent(HistoryEventType.PRESCRIPTION, at,
                    paperNo != null ? paperNo : rs.getString("rx_no"), id, details);
            }, patientId);
    }

    private record Line(long prescriptionId, int lineNo, long itemId, String dose, String frequencyCode,
            String whenCode, int days, BigDecimal qty, String unit) {
    }
}
