package com.zettab.ahms.settings;

import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Lets a test in another package put a setting to any value, including "not set" which the API cannot do, and puts
 * the earlier values back on {@link #close()}.
 */
public final class SettingOverrides implements AutoCloseable {

    private final JdbcTemplate jdbc;
    private final SettingsService settings;
    private final Map<String, String> before = new HashMap<>();

    public SettingOverrides(JdbcTemplate jdbc, SettingsService settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    public void set(String key, String value) {
        if (!before.containsKey(key)) {
            before.put(key, jdbc.queryForObject("SELECT value FROM core.setting WHERE setting_key = ?", String.class, key));
        }
        write(key, value);
    }

    @Override
    public void close() {
        before.forEach(this::write);
        before.clear();
    }

    private void write(String key, String value) {
        jdbc.update("UPDATE core.setting SET value = ? WHERE setting_key = ?", value, key);
        settings.dropCacheAfterCommit();
    }
}
