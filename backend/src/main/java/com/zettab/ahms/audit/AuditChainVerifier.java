package com.zettab.ahms.audit;

import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Walks the whole chain in id order and finds the first row that does not hash or link correctly. */
@Component
public class AuditChainVerifier {

    /** Rows fetched per round trip; the table is streamed, never loaded as a whole. */
    private static final int FETCH_SIZE = 1_000;

    private static final String SELECT_ALL =
        "SELECT id, at, user_id, device_id, ip_address, action, entity, entity_id, before_hash, after_hash, "
            + "details::text AS details, prev_hash, hash FROM audit.audit_event ORDER BY id";

    private final JdbcTemplate jdbc;

    AuditChainVerifier(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.jdbc.setFetchSize(FETCH_SIZE);
    }

    /** A transaction is needed so the database streams the rows instead of sending them all at once. */
    @Transactional(readOnly = true)
    public AuditChainResult verify() {
        return jdbc.query(SELECT_ALL, AuditChainVerifier::walk);
    }

    private static AuditChainResult walk(ResultSet rs) throws SQLException {
        String expectedPrev = AuditHasher.GENESIS;
        long checked = 0;
        while (rs.next()) {
            checked++;
            AuditEvent event = new AuditEvent(rs.getString("user_id"), rs.getString("device_id"),
                rs.getString("ip_address"), rs.getString("action"), rs.getString("entity"),
                rs.getString("entity_id"), rs.getString("before_hash"), rs.getString("after_hash"), null);
            String storedHash = rs.getString("hash");
            String recomputed = AuditHasher.hash(rs.getString("prev_hash"), rs.getTimestamp("at").toInstant(),
                event, rs.getString("details"));
            if (!expectedPrev.equals(rs.getString("prev_hash")) || !recomputed.equals(storedHash)) {
                return new AuditChainResult(false, checked, rs.getLong("id"));
            }
            expectedPrev = storedHash;
        }
        return new AuditChainResult(true, checked, null);
    }
}
