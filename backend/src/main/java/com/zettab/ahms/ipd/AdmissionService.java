package com.zettab.ahms.ipd;

import com.zettab.ahms.billing.PayerType;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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

    /** The admission a patient was in at that moment. */
    @Transactional(readOnly = true)
    public Optional<Stay> at(long patientId, Instant moment) {
        Timestamp at = Timestamp.from(moment);
        return jdbc.query("SELECT id, ward_type FROM ipd.admission WHERE patient_id = ? AND admitted_at <= ? "
                + "AND (discharged_at IS NULL OR discharged_at > ?) ORDER BY admitted_at DESC LIMIT 1",
            (rs, row) -> new Stay(rs.getLong("id"), PayerType.valueOf(rs.getString("ward_type"))), patientId, at, at)
            .stream().findFirst();
    }

    /** An admission with the kind of ward, which decides whether the patient pays. */
    public record Stay(long id, PayerType wardType) {
    }

    public record Admission(long id, String admissionNo, boolean open) {
    }
}
