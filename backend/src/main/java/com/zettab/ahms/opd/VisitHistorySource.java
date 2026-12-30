package com.zettab.ahms.opd;

import com.zettab.ahms.patient.history.HistoryEvent;
import com.zettab.ahms.patient.history.HistoryEventType;
import com.zettab.ahms.patient.history.PatientHistorySource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The patient's visits in the clinical history. The consultation amount is not read, and BILLED is shown as
 * COMPLETED: the history carries no payment information.
 */
@Component
class VisitHistorySource implements PatientHistorySource {

    private final JdbcTemplate jdbc;
    private final DoctorProfileService doctors;

    VisitHistorySource(JdbcTemplate jdbc, DoctorProfileService doctors) {
        this.jdbc = jdbc;
        this.doctors = doctors;
    }

    @Override
    public Set<HistoryEventType> types() {
        return Set.of(HistoryEventType.VISIT);
    }

    @Override
    public List<HistoryEvent> events(long patientId) {
        Map<Long, String> names = doctors.list().stream()
            .collect(Collectors.toMap(DoctorProfileView::id, DoctorProfileView::name));
        return jdbc.query("SELECT id, visit_no, doctor_id, visit_type, status, source, created_at FROM opd.visit "
            + "WHERE patient_id = ?", (rs, i) -> {
                VisitStatus status = VisitStatus.valueOf(rs.getString("status"));
                return new HistoryEvent(HistoryEventType.VISIT, rs.getTimestamp("created_at").toInstant(),
                    rs.getString("visit_no"), rs.getLong("id"),
                    Map.of("doctorId", String.valueOf(rs.getLong("doctor_id")),
                        "doctorName", names.get(rs.getLong("doctor_id")),
                        "visitType", rs.getString("visit_type"),
                        "status", (status == VisitStatus.BILLED ? VisitStatus.COMPLETED : status).name(),
                        "source", rs.getString("source")));
            }, patientId);
    }
}
