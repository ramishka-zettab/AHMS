package com.zettab.ahms.patient.duplicate;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Looks for patients who may be the same person as one patient, and puts each likely pair in the review queue. It only
 * ever adds flags: it never changes, merges or deletes a patient record. Registration and the offline upload remap call
 * {@link #checkPatient} once the patient is saved (AHMS-49, AHMS-25).
 * <p>
 * The database picks the candidates (they share the date of birth, mobile number, NIC, or first or last name, compared
 * case-insensitively); {@link DuplicateScorer} then scores each one with the weights in {@code patient.duplicate_rule}.
 */
@Service
public class DuplicateCheckService {

    static final String ACTOR = "system";
    static final String ENTITY = "duplicate_flag";
    static final String ACTION_FLAGGED = "DUPLICATE_FLAGGED";

    private static final String PROFILE_COLUMNS = "p.id, p.first_name, p.last_name, p.date_of_birth, p.nic, c.mobile";
    private static final String PROFILE_FROM = " FROM patient.patient p LEFT JOIN patient.patient_contact c "
        + "ON c.patient_id = p.id";

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    DuplicateCheckService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /**
     * Scores the patient against every likely match and flags the pairs at or above the threshold. A pair that already
     * has a flag (in either direction, whatever its status) gets no second one.
     *
     * @return the ids of the flags created by this call
     * @throws IllegalArgumentException when there is no such patient
     */
    @Transactional
    public List<Long> checkPatient(long patientId) {
        PatientProfile subject = jdbc.query("SELECT " + PROFILE_COLUMNS + PROFILE_FROM + " WHERE p.id = ?",
            (rs, i) -> profile(rs), patientId).stream().findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown patient " + patientId));
        DuplicateRules rules = loadRules();

        List<Long> created = new ArrayList<>();
        for (PatientProfile candidate : candidates(subject)) {
            DuplicateScore score = DuplicateScorer.score(subject, candidate, rules);
            if (score.flagged()) {
                Long flagId = insertFlag(subject.id(), candidate.id(), score);
                if (flagId != null) {
                    audit(flagId, subject.id(), candidate.id(), score);
                    created.add(flagId);
                }
            }
        }
        return created;
    }

    DuplicateRules loadRules() {
        Map<String, Integer> values = new HashMap<>();
        jdbc.query("SELECT rule_key, value FROM patient.duplicate_rule",
            rs -> {
                values.put(rs.getString("rule_key"), rs.getInt("value"));
            });
        return DuplicateRules.from(values);
    }

    private List<PatientProfile> candidates(PatientProfile subject) {
        return jdbc.query("SELECT " + PROFILE_COLUMNS + PROFILE_FROM + " WHERE p.id <> ? AND ("
            + "p.date_of_birth = ? "
            + "OR (?::text <> '' AND c.mobile = ?) "
            + "OR (?::text <> '' AND upper(p.nic) = upper(?)) "
            + "OR (?::text <> '' AND lower(btrim(p.first_name)) = lower(btrim(?))) "
            + "OR (?::text <> '' AND lower(btrim(p.last_name)) = lower(btrim(?))))",
            (rs, i) -> profile(rs), subject.id(), Date.valueOf(subject.dateOfBirth()),
            text(subject.mobile()), text(subject.mobile()), text(subject.nic()), text(subject.nic()),
            text(subject.firstName()), text(subject.firstName()), text(subject.lastName()), text(subject.lastName()));
    }

    /** The new flag's id, or null when the pair already has a flag (also when another request just created it). */
    private Long insertFlag(long patientId, long candidateId, DuplicateScore score) {
        return jdbc.queryForList("INSERT INTO patient.duplicate_flag (patient_id, candidate_patient_id, score, reasons) "
            + "VALUES (?, ?, ?, string_to_array(?, ',')) ON CONFLICT DO NOTHING RETURNING id", Long.class,
            patientId, candidateId, score.score(), String.join(",", score.reasons())).stream().findFirst().orElse(null);
    }

    /** References only: ids, the score and rule keys. Never a name, NIC or phone number. */
    private void audit(long flagId, long patientId, long candidateId, DuplicateScore score) {
        audit.record(new AuditEvent(ACTOR, null, null, ACTION_FLAGGED, ENTITY, String.valueOf(flagId), null, null,
            Map.of("patientId", String.valueOf(patientId), "candidatePatientId", String.valueOf(candidateId),
                "score", String.valueOf(score.score()), "reasons", String.join(",", score.reasons()))));
    }

    private static PatientProfile profile(ResultSet rs) throws SQLException {
        Date dob = rs.getDate("date_of_birth");
        return new PatientProfile(rs.getLong("id"), rs.getString("first_name"), rs.getString("last_name"),
            dob == null ? null : dob.toLocalDate(), rs.getString("mobile"), rs.getString("nic"));
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }
}
