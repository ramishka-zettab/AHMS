package com.zettab.ahms.ipd;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What people change on a bed by hand, for ward setup (AHMS-74) and the bed board (AHMS-79). Callers check the scope. */
@Service
class BedStateService {

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    BedStateService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /**
     * Making a bed free that already is free changes nothing.
     *
     * @throws IpdConflictException when the bed is no longer as the person saw it
     */
    @Transactional
    public void change(long bedId, BedStateRequest request, By by) {
        if (!request.from().mayBecome(request.to())) {
            throw invalid("to", "invalid");
        }
        if (request.reason() == null && request.from().needsReasonFor(request.to())) {
            throw invalid("reason", "NotBlank");
        }
        BedState now = jdbc.query("SELECT state FROM ipd.bed WHERE id = ? FOR NO KEY UPDATE",
                (rs, row) -> BedState.valueOf(rs.getString("state")), bedId).stream().findFirst()
            .orElseThrow(IpdNotFoundException::new);
        if (now == BedState.FREE && request.to() == BedState.FREE) {
            return;
        }
        if (now != request.from()) {
            throw new IpdConflictException();
        }
        jdbc.update("UPDATE ipd.bed SET state = ? WHERE id = ?", request.to().name(), bedId);
        jdbc.update("INSERT INTO ipd.bed_state_change (bed_id, from_state, to_state, reason, changed_by, event_at) "
            + "VALUES (?, ?, ?, ?, ?, ?)", bedId, now.name(), request.to().name(), request.reason(), by.userId(),
            Timestamp.from(by.at()));
        // The reason is free text, so it stays out of the audit.
        audit.record(new AuditEvent(by.userId(), by.deviceId(), by.ip(), "BED_STATE_CHANGED", "bed",
            String.valueOf(bedId), null, null, Map.of("from", now.name(), "to", request.to().name())));
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    /** Who did it, where and when; no device for an online call. */
    record By(String userId, String deviceId, String ip, Instant at) {
    }
}
