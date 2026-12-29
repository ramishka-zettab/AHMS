package com.zettab.ahms.sync;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** For a module whose record must reach the computers again although nothing about it was written (AHMS-272). */
@Service
public class ChangeMarks {

    private final JdbcTemplate jdbc;

    ChangeMarks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Marks as changed those of the records that have not changed since {@code since}. One statement, so it must not
     * run inside a transaction that goes on to take other locks.
     */
    public void markIfUnchangedSince(String entity, List<Long> ids, Instant since) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.query("SELECT sync.mark_change(entity, entity_id) FROM sync.change_mark "
            + "WHERE entity = ? AND entity_id = ANY (?) AND changed_at < ? ORDER BY entity_id", ps -> {
                ps.setString(1, entity);
                ps.setArray(2, ps.getConnection().createArrayOf("bigint", ids.toArray()));
                ps.setTimestamp(3, Timestamp.from(since));
            }, rs -> {
            });
    }
}
