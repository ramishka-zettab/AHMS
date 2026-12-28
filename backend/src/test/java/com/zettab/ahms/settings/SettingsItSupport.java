package com.zettab.ahms.settings;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests that commit setting changes: the seeded rows are put back afterwards, because the test database is shared
 * and setting rows cannot be deleted. History and audit rows stay, so tests look only at their own.
 */
abstract class SettingsItSupport extends PostgresIntegrationTest {

    static final String ADMIN = "settings.edit:F";
    static final String CLINICIAN = "settings.clinical.approve:F";
    private static final String STATE = "value, pending_value, pending_by, pending_at, updated_by, updated_at, "
        + "lock_version";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SettingsService settings;

    private List<Map<String, Object>> before;

    @BeforeEach
    void remember() {
        before = jdbc.queryForList("SELECT setting_key, " + STATE + " FROM core.setting");
        settings.dropCacheAfterCommit();
    }

    @AfterEach
    void restore() {
        for (Map<String, Object> row : before) {
            jdbc.update("UPDATE core.setting SET value = ?, pending_value = ?, pending_by = ?, pending_at = ?, "
                    + "updated_by = ?, updated_at = ?, lock_version = ? WHERE setting_key = ?",
                row.get("value"), row.get("pending_value"), row.get("pending_by"), row.get("pending_at"),
                row.get("updated_by"), row.get("updated_at"), row.get("lock_version"), row.get("setting_key"));
        }
        settings.dropCacheAfterCommit();
    }

    /** A real user, because the change columns are foreign keys to core.app_user. */
    String newUser() {
        return String.valueOf(jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) "
            + "VALUES (?, 'Test') RETURNING id", Long.class, "it-" + UUID.randomUUID()));
    }

    HttpResponse<String> send(String method, String path, String user, String grants, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        if (user != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    /** The row with this key in a list response. */
    static JsonNode row(HttpResponse<String> response, String key) {
        for (JsonNode row : json(response)) {
            if (row.get("key").asString().equals(key)) {
                return row;
            }
        }
        throw new AssertionError("No row " + key);
    }

    long version(String key) {
        return jdbc.queryForObject("SELECT lock_version FROM core.setting WHERE setting_key = ?", Long.class, key);
    }

    String stored(String column, String key) {
        return jdbc.queryForObject("SELECT " + column + "::text FROM core.setting WHERE setting_key = ?",
            String.class, key);
    }

    String change(String key, String value) {
        return "{\"key\":\"" + key + "\",\"value\":" + (value == null ? "null" : "\"" + value + "\"")
            + ",\"lockVersion\":" + version(key) + "}";
    }

    static String changes(String... entries) {
        return "{\"changes\":[" + String.join(",", entries) + "]}";
    }

    HttpResponse<String> save(String user, String... entries) throws Exception {
        return send("PUT", "/api/v1/admin/settings", user, ADMIN, changes(entries));
    }

    List<Map<String, Object>> auditRows(String user) {
        return jdbc.queryForList("SELECT action, entity, entity_id, details::text AS details, before_hash, after_hash "
            + "FROM audit.audit_event WHERE user_id = ? ORDER BY id", user);
    }
}
