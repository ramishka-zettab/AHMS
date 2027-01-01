package com.zettab.ahms.ipd;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
     * The same change again changes nothing. Making a bed free that already is free only takes over the mark.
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
        Held held = jdbc.query("SELECT state, state_mark FROM ipd.bed WHERE id = ? FOR NO KEY UPDATE",
                (rs, row) -> new Held(BedState.valueOf(rs.getString("state")), rs.getObject("state_mark", UUID.class)),
                bedId).stream().findFirst()
            .orElseThrow(IpdNotFoundException::new);
        BedState now = held.state();
        if (held.mark().equals(request.mark())) {
            return;
        }
        if (now == BedState.FREE && request.to() == BedState.FREE) {
            // The person's next change may already build on this one, so its mark is taken over.
            jdbc.update("UPDATE ipd.bed SET state_mark = COALESCE(?, state_mark) WHERE id = ?", request.mark(), bedId);
            return;
        }
        if (now != request.from() || !held.mark().equals(request.seen())) {
            throw new IpdConflictException();
        }
        jdbc.update("UPDATE ipd.bed SET state = ?, state_mark = COALESCE(?, gen_random_uuid()) WHERE id = ?",
            request.to().name(), request.mark(), bedId);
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

    private record Held(BedState state, UUID mark) {
    }

    /** Who did it, where and when; no device for an online call. */
    record By(String userId, String deviceId, String ip, Instant at) {
    }
}
