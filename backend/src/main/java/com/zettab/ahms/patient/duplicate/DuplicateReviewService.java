package com.zettab.ahms.patient.duplicate;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The review queue of possible duplicates (decision SC2). A reviewer says "not the same person" (with a reason) or
 * "confirmed duplicate" (naming the primary record), and can undo either. In release 1 a decision only sets fields on
 * the flag: no patient row is changed, merged or deleted. Every decision and undo is audited in the same transaction,
 * with ids only: the free-text reason stays on the flag and is not copied to the audit log.
 * <p>
 * A flag changes state through one conditional UPDATE ({@code WHERE status = ...}), so two reviewers acting on the same
 * flag cannot both succeed: the second one gets 409.
 */
@Service
public class DuplicateReviewService {

    static final int MIN_REASON_LENGTH = 4;
    static final int MAX_REASON_LENGTH = 500;
    static final String OPEN = "OPEN";
    static final String NOT_DUPLICATE = "NOT_DUPLICATE";
    static final String CONFIRMED = "CONFIRMED";
    private static final Set<String> STATUSES = Set.of(OPEN, NOT_DUPLICATE, CONFIRMED);

    private static final String SELECT = "SELECT f.id, f.status, f.score, f.reasons, f.created_at, f.decision_reason, "
        + "f.primary_patient_id, f.decided_by, f.decided_at, "
        + patientColumns("p", "pc", "p_") + ", " + patientColumns("c", "cc", "c_") + " "
        + "FROM patient.duplicate_flag f "
        + "JOIN patient.patient p ON p.id = f.patient_id "
        + "LEFT JOIN patient.patient_contact pc ON pc.patient_id = p.id "
        + "JOIN patient.patient c ON c.id = f.candidate_patient_id "
        + "LEFT JOIN patient.patient_contact cc ON cc.patient_id = c.id ";

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    DuplicateReviewService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    private static String patientColumns(String patient, String contact, String prefix) {
        return patient + ".id AS " + prefix + "id, " + patient + ".pid AS " + prefix + "pid, "
            + patient + ".first_name AS " + prefix + "first_name, " + patient + ".last_name AS " + prefix
            + "last_name, " + patient + ".date_of_birth AS " + prefix + "dob, " + patient + ".sex_code AS " + prefix
            + "sex, " + contact + ".mobile AS " + prefix + "mobile, " + patient + ".nic AS " + prefix + "nic, "
            + contact + ".city_code AS " + prefix + "city, " + patient + ".status AS " + prefix + "status";
    }

    /** One page of flags with the given status (OPEN when null), highest score first. */
    @Transactional
    public PageResult<DuplicateFlagView> list(String status, PageQuery page, String actor, String ip) {
        String wanted = status == null || status.isBlank() ? OPEN : status;
        if (!STATUSES.contains(wanted)) {
            throw new InvalidInputException(List.of(FieldIssue.of("status", "Pattern")));
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM patient.duplicate_flag WHERE status = ?", Long.class,
            wanted);
        List<DuplicateFlagView> items = jdbc.query(SELECT + "WHERE f.status = ? ORDER BY f.score DESC, f.id "
            + "LIMIT ? OFFSET ?", (rs, i) -> view(rs), wanted, page.size(), (long) page.page() * page.size());
        recordViews(items, actor, ip);
        return PageResult.of(items, page, total == null ? 0 : total);
    }

    @Transactional
    public DuplicateFlagView get(long id, String actor, String ip) {
        DuplicateFlagView flag = find(id);
        recordViews(List.of(flag), actor, ip);
        return flag;
    }

    /** The queue shows identifiers of both patients, so each one shown is recorded once per read (AHMS-30). */
    private void recordViews(List<DuplicateFlagView> flags, String actor, String ip) {
        flags.stream().flatMap(flag -> Stream.of(flag.patient().id(), flag.candidate().id())).distinct()
            .forEach(patientId -> audit.record(new AuditEvent(actor, null, ip, "PATIENT_RECORD_VIEWED", "patient",
                String.valueOf(patientId), null, null, Map.of("view", "duplicate-review"))));
    }

    /** "These are two different people." Needs a reason of 4 to 500 characters once trimmed. */
    @Transactional
    public DuplicateFlagView markNotDuplicate(long id, String reason, String actor, String ip) {
        String trimmed = validReason(reason);
        DuplicateFlagView flag = find(id);
        int rows = jdbc.update("UPDATE patient.duplicate_flag SET status = 'NOT_DUPLICATE', decision_reason = ?, "
            + "decided_by = ?, decided_at = now() WHERE id = ? AND status = 'OPEN'", trimmed, actor, id);
        requireChanged(rows);
        record("DUPLICATE_MARKED_NOT_DUPLICATE", flag, actor, ip, Map.of());
        return find(id);
    }

    /** "These are the same person": links the pair and names the primary record. Changes no patient data. */
    @Transactional
    public DuplicateFlagView confirm(long id, long primaryPatientId, String actor, String ip) {
        DuplicateFlagView flag = find(id);
        if (primaryPatientId != flag.patient().id() && primaryPatientId != flag.candidate().id()) {
            throw new InvalidInputException(List.of(FieldIssue.of("primaryPatientId", "Pair")));
        }
        int rows = jdbc.update("UPDATE patient.duplicate_flag SET status = 'CONFIRMED', primary_patient_id = ?, "
            + "decided_by = ?, decided_at = now() WHERE id = ? AND status = 'OPEN'", primaryPatientId, actor, id);
        requireChanged(rows);
        record("DUPLICATE_CONFIRMED", flag, actor, ip, Map.of("primaryPatientId", String.valueOf(primaryPatientId)));
        return find(id);
    }

    /** Puts a decided flag back in the queue and clears the decision. An OPEN flag cannot be undone (409). */
    @Transactional
    public DuplicateFlagView undo(long id, String actor, String ip) {
        DuplicateFlagView flag = find(id);
        List<String> previous = jdbc.queryForList("UPDATE patient.duplicate_flag f SET status = 'OPEN', "
            + "decision_reason = NULL, primary_patient_id = NULL, decided_by = NULL, decided_at = NULL "
            + "FROM (SELECT id, status FROM patient.duplicate_flag WHERE id = ? FOR UPDATE) old "
            + "WHERE f.id = old.id AND old.status <> 'OPEN' RETURNING old.status", String.class, id);
        requireChanged(previous.size());
        record("DUPLICATE_DECISION_UNDONE", flag, actor, ip, Map.of("undoneStatus", previous.get(0)));
        return find(id);
    }

    private DuplicateFlagView find(long id) {
        return jdbc.query(SELECT + "WHERE f.id = ?", (rs, i) -> view(rs), id).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static void requireChanged(int rows) {
        if (rows == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }

    static String validReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new InvalidInputException(List.of(FieldIssue.of("reason", "NotBlank")));
        }
        String trimmed = reason.trim();
        if (trimmed.length() < MIN_REASON_LENGTH || trimmed.length() > MAX_REASON_LENGTH) {
            throw new InvalidInputException(List.of(FieldIssue.of("reason", "Size")));
        }
        return trimmed;
    }

    private void record(String action, DuplicateFlagView flag, String actor, String ip, Map<String, String> extra) {
        Map<String, String> details = new HashMap<>(extra);
        details.put("patientId", String.valueOf(flag.patient().id()));
        details.put("candidatePatientId", String.valueOf(flag.candidate().id()));
        audit.record(new AuditEvent(actor, null, ip, action, DuplicateCheckService.ENTITY, String.valueOf(flag.id()),
            null, null, details));
    }

    private static DuplicateFlagView view(ResultSet rs) throws SQLException {
        Array reasons = rs.getArray("reasons");
        return new DuplicateFlagView(rs.getLong("id"), rs.getString("status"), rs.getInt("score"),
            Arrays.asList((String[]) reasons.getArray()), instant(rs.getTimestamp("created_at")),
            rs.getString("decision_reason"), rs.getObject("primary_patient_id", Long.class), rs.getString("decided_by"),
            instant(rs.getTimestamp("decided_at")), patient(rs, "p_"), patient(rs, "c_"));
    }

    private static DuplicatePatient patient(ResultSet rs, String prefix) throws SQLException {
        java.sql.Date dob = rs.getDate(prefix + "dob");
        return new DuplicatePatient(rs.getLong(prefix + "id"), rs.getString(prefix + "pid"),
            rs.getString(prefix + "first_name"), rs.getString(prefix + "last_name"),
            dob == null ? null : dob.toLocalDate(), rs.getString(prefix + "sex"), rs.getString(prefix + "mobile"),
            rs.getString(prefix + "nic"), rs.getString(prefix + "city"), rs.getString(prefix + "status"));
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
