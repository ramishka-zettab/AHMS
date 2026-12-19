package com.zettab.ahms.audit;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the audit log. Call {@link #record} inside the transaction of the action being audited, so the audit row
 * commits or rolls back with it.
 */
@Service
public class AuditService {

    /** Key of the advisory lock that makes writers take the chain one at a time. Used only by this class. */
    private static final long CHAIN_LOCK_KEY = 1_310_001L;

    private final JdbcTemplate jdbc;
    private final Clock clock;

    AuditService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Appends one event to the chain. The lock is held until the caller's transaction ends, so row ids follow
     * commit order and the chain has no forks.
     *
     * @throws IllegalArgumentException when userId, action or entity is blank
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public AuditRecord record(AuditEvent event) {
        requireText(event.userId(), "userId");
        requireText(event.action(), "action");
        requireText(event.entity(), "entity");

        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> { }, CHAIN_LOCK_KEY);
        List<String> last = jdbc.queryForList(
            "SELECT hash FROM audit.audit_event ORDER BY id DESC LIMIT 1", String.class);
        String prevHash = last.isEmpty() ? AuditHasher.GENESIS : last.get(0);

        Instant at = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        String detailsJson = AuditHasher.detailsJson(event.details());
        String hash = AuditHasher.hash(prevHash, at, event, detailsJson);

        Long id = jdbc.queryForObject(
            "INSERT INTO audit.audit_event (at, user_id, device_id, ip_address, action, entity, entity_id, "
                + "before_hash, after_hash, details, prev_hash, hash) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::json, ?, ?) RETURNING id",
            Long.class,
            at.atOffset(ZoneOffset.UTC), event.userId(), event.deviceId(), event.ipAddress(), event.action(),
            event.entity(), event.entityId(), event.beforeHash(), event.afterHash(), detailsJson, prevHash, hash);
        return new AuditRecord(id, hash);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("audit " + name + " is required");
        }
    }
}
