package com.zettab.ahms.sync;

import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Remembers each computer's own run of offline edits of a record ({@code sync.device_edit}). A computer that edits a
 * record twice while offline sends both edits from the same version; the second is not a clash with the first. Call
 * it in the transaction that holds the record's row lock.
 */
@Component
public class DeviceEdits {

    private final JdbcTemplate jdbc;

    DeviceEdits(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** True when nobody but this computer has written the record since {@code baseVersion}. */
    public boolean isBasedOn(String deviceId, String entity, String entityId, long baseVersion, long currentVersion) {
        if (baseVersion == currentVersion) {
            return true;
        }
        Integer own = jdbc.queryForObject("SELECT count(*) FROM sync.device_edit WHERE device_id = ? AND entity = ? "
            + "AND entity_id = ? AND result_version = ? AND base_version <= ? AND result_version > ?", Integer.class,
            deviceId, entity, entityId, currentVersion, baseVersion, baseVersion);
        return own != null && own > 0;
    }

    /** This computer's edit took the record from {@code fromVersion} to {@code toVersion}. */
    public void record(String deviceId, String entity, String entityId, long fromVersion, long toVersion) {
        jdbc.update("INSERT INTO sync.device_edit AS e (device_id, entity, entity_id, base_version, result_version) "
            + "VALUES (?, ?, ?, ?, ?) ON CONFLICT (device_id, entity, entity_id) DO UPDATE SET base_version = "
            + "CASE WHEN e.result_version = EXCLUDED.base_version THEN e.base_version ELSE EXCLUDED.base_version END, "
            + "result_version = EXCLUDED.result_version", deviceId, entity, entityId, fromVersion, toVersion);
    }

    /** The computer whose offline edit produced this version; empty when it was written another way. */
    Optional<String> writerOf(String entity, String entityId, long version) {
        return jdbc.queryForList("SELECT device_id FROM sync.device_edit WHERE entity = ? AND entity_id = ? "
            + "AND result_version = ?", String.class, entity, entityId, version).stream().findFirst();
    }
}
