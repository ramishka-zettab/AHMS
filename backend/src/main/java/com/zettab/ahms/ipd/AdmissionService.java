package com.zettab.ahms.ipd;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What other modules may ask about admissions. Admitting a patient comes with AHMS-82. */
@Service
public class AdmissionService {

    private final JdbcTemplate jdbc;

    AdmissionService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Every admission of a patient, newest first; at most one is open. */
    @Transactional(readOnly = true)
    public List<Admission> of(long patientId) {
        return jdbc.query("SELECT id, admission_no, status = 'ADMITTED' AS open FROM ipd.admission "
                + "WHERE patient_id = ? ORDER BY admitted_at DESC, id DESC",
            (rs, row) -> new Admission(rs.getLong("id"), rs.getString("admission_no"), rs.getBoolean("open")),
            patientId);
    }

    public record Admission(long id, String admissionNo, boolean open) {
    }
}
