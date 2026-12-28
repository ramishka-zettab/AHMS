package com.zettab.ahms.patient.duplicate;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Looks for patients who may be the same person as one patient, and puts each likely pair in the review queue. It only
 * ever adds flags: it never changes, merges or deletes a patient record. Registration and the offline upload remap call
 * {@link #checkPatient} once the patient is saved (AHMS-49, AHMS-25).
 * <p>
 * Candidates come from two passes. The database finds patients who share the date of birth, mobile number or NIC. A
 * name pass in Java then keeps every patient whose normalised full name equals the subject's or is within
 * {@code SIMILAR_NAME_MAX_EDITS} of it, using the same normalisation and distance as {@link DuplicateScorer}, so the
 * search is never narrower than the scorer. The name pass streams every other patient's name once per check.
 * {@link DuplicateScorer} then scores each candidate with the {@code limits.duplicate_*} settings.
 */
@Service
public class DuplicateCheckService {

    static final String ACTOR = "system";
    static final String ENTITY = "duplicate_flag";
    static final String ACTION_FLAGGED = "DUPLICATE_FLAGGED";

    private static final String PROFILE_COLUMNS = "p.id, p.first_name, p.last_name, p.date_of_birth, p.nic, c.mobile";
    private static final String PROFILE_FROM = " FROM patient.patient p LEFT JOIN patient.patient_contact c "
        + "ON c.patient_id = p.id";

    private static final Map<String, String> RULE_SETTINGS = Map.of(
        DuplicateRules.SAME_NAME, SettingKeys.LIMITS_DUPLICATE_SAME_NAME,
        DuplicateRules.SIMILAR_NAME, SettingKeys.LIMITS_DUPLICATE_SIMILAR_NAME,
        DuplicateRules.SAME_DOB, SettingKeys.LIMITS_DUPLICATE_SAME_DOB,
        DuplicateRules.SAME_PHONE, SettingKeys.LIMITS_DUPLICATE_SAME_PHONE,
        DuplicateRules.SAME_NIC, SettingKeys.LIMITS_DUPLICATE_SAME_NIC,
        DuplicateRules.FLAG_THRESHOLD, SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD,
        DuplicateRules.SIMILAR_NAME_MAX_EDITS, SettingKeys.LIMITS_DUPLICATE_NAME_MAX_EDITS);

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final SettingsService settings;

    DuplicateCheckService(JdbcTemplate jdbc, AuditService audit, SettingsService settings) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.settings = settings;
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
        for (PatientProfile candidate : candidates(subject, rules)) {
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

    /**
     * Likely matches for a patient who is not saved yet, highest score first. It reads only: no flag, no audit row.
     * The subject's id is ignored (use 0); any of its other fields may be null.
     */
    @Transactional(readOnly = true)
    public List<DuplicateMatch> preview(PatientProfile subject) {
        DuplicateRules rules = loadRules();
        List<DuplicateMatch> matches = new ArrayList<>();
        for (PatientProfile candidate : candidates(subject, rules)) {
            DuplicateScore score = DuplicateScorer.score(subject, candidate, rules);
            if (score.flagged()) {
                matches.add(jdbc.queryForObject("SELECT pid, first_name, last_name FROM patient.patient WHERE id = ?",
                    (rs, i) -> new DuplicateMatch(rs.getString("pid"), rs.getString("first_name"),
                        rs.getString("last_name"), score.score(), score.reasons()), candidate.id()));
            }
        }
        matches.sort(Comparator.comparingInt(DuplicateMatch::score).reversed().thenComparing(DuplicateMatch::pid));
        return matches;
    }

    DuplicateRules loadRules() {
        Map<String, Integer> values = new HashMap<>();
        RULE_SETTINGS.forEach((rule, key) -> settings.integer(key).ifPresent(value -> values.put(rule, value)));
        return DuplicateRules.from(values);
    }

    private List<PatientProfile> candidates(PatientProfile subject, DuplicateRules rules) {
        Set<Long> ids = new HashSet<>(jdbc.queryForList("SELECT p.id" + PROFILE_FROM + " WHERE p.id <> ? AND ("
            + "p.date_of_birth = ? "
            + "OR (?::text <> '' AND c.mobile = ?) "
            + "OR (?::text <> '' AND upper(p.nic) = upper(?)))", Long.class,
            subject.id(), subject.dateOfBirth() == null ? null : Date.valueOf(subject.dateOfBirth()),
            text(subject.mobile()), text(subject.mobile()), text(subject.nic()), text(subject.nic())));
        ids.addAll(similarNameIds(subject, rules.similarNameMaxEdits()));
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query(con -> {
            var ps = con.prepareStatement("SELECT " + PROFILE_COLUMNS + PROFILE_FROM + " WHERE p.id = ANY(?)");
            ps.setArray(1, con.createArrayOf("bigint", ids.toArray()));
            return ps;
        }, (rs, i) -> profile(rs));
    }

    /** Ids of other patients whose normalised full name equals the subject's or is within maxEdits of it. */
    private List<Long> similarNameIds(PatientProfile subject, int maxEdits) {
        String name = NameNormaliser.normalise(text(subject.firstName()) + " " + text(subject.lastName()));
        List<Long> ids = new ArrayList<>();
        if (name.isEmpty()) {
            return ids;
        }
        jdbc.query("SELECT id, first_name, last_name FROM patient.patient WHERE id <> ?", rs -> {
            String other = NameNormaliser.normalise(text(rs.getString("first_name")) + " "
                + text(rs.getString("last_name")));
            if (!other.isEmpty() && Math.abs(other.length() - name.length()) <= maxEdits
                && (other.equals(name) || NameNormaliser.distance(name, other) <= maxEdits)) {
                ids.add(rs.getLong("id"));
            }
        }, subject.id());
        return ids;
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
