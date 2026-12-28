package com.zettab.ahms.settings;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Lets another module's test put a value in force, or unset it again (which the admin API cannot do). The caller unsets
 * what it set: the test database is shared.
 */
public final class TestSettings {

    private TestSettings() {
    }

    public static void set(JdbcTemplate jdbc, SettingsService settings, String key, String value) {
        jdbc.update("UPDATE core.setting SET value = ? WHERE setting_key = ?", value, key);
        settings.dropCacheAfterCommit();
    }
}
