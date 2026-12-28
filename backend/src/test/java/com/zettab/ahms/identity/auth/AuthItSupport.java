package com.zettab.ahms.identity.auth;

import com.zettab.ahms.settings.SettingOverrides;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.support.MutableClock;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Users with real credentials, the HTTP calls, and putting the clock and settings back after each test. */
abstract class AuthItSupport extends PostgresIntegrationTest {

    static final String LOGIN = "/api/v1/auth/login";
    static final String REFRESH = "/api/v1/auth/refresh";
    static final String LOGOUT = "/api/v1/auth/logout";
    static final String RESET = "/api/v1/auth/password-reset";
    /** A signed-in user gets 404 here and anyone else 401, so it tests sign-in without any permission. */
    static final String SIGNED_IN_PROBE = "/api/v1/nothing-here";

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    SettingsService settingsService;

    @Autowired
    PasswordHasher hasher;

    @Autowired
    TransactionTemplate transactions;

    SettingOverrides settings;

    @BeforeEach
    void prepare() {
        clock.reset();
        settings = new SettingOverrides(jdbc, settingsService);
    }

    @AfterEach
    void putBack() {
        clock.reset();
        settings.close();
    }

    record Account(long id, String username, String password) {
    }

    static String newPassword() {
        byte[] bytes = new byte[18];
        new SecureRandom().nextBytes(bytes);
        return "Pw-" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    Account newAccount(String... roles) {
        String username = "auth-" + UUID.randomUUID();
        String password = newPassword();
        long id = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Auth Test') "
            + "RETURNING id", Long.class, username);
        jdbc.update("INSERT INTO core.user_credential (user_id, password_hash, password_changed_at) "
            + "VALUES (?, ?, now())", id, hasher.hash(password));
        for (String role : roles) {
            addRole(id, role);
        }
        return new Account(id, username, password);
    }

    void addRole(long userId, String role) {
        jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role WHERE code = ?",
            userId, role);
    }

    /** The sign-in rows first: they do not vanish with the user. */
    void deleteUser(String username) {
        String user = "(SELECT id FROM core.app_user WHERE lower(username) = lower(?))";
        jdbc.update("DELETE FROM core.auth_used_refresh_token WHERE session_id IN "
            + "(SELECT id FROM core.auth_session WHERE user_id = " + user + ")", username);
        for (String table : List.of("auth_session", "password_reset", "user_credential")) {
            jdbc.update("DELETE FROM core." + table + " WHERE user_id = " + user, username);
        }
        jdbc.update("DELETE FROM core.app_user WHERE lower(username) = lower(?)", username);
    }

    /**
     * Runs the call and makes the change in the middle of it: after the call has read the user and hashed the
     * password, before it takes the user's row lock.
     */
    <T> T changedDuring(long userId, Callable<T> call, Runnable change) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<T> result = transactions.execute(status -> {
                jdbc.queryForList("SELECT id FROM core.app_user WHERE id = ? FOR UPDATE", userId);
                Future<T> running = pool.submit(call);
                awaitBlockedByThisTransaction(running);
                change.run();
                return running;
            });
            return result.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    private void awaitBlockedByThisTransaction(Future<?> running) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_locks WHERE NOT granted "
                + "AND pg_backend_pid() = ANY (pg_blocking_pids(pid)))", Boolean.class))) {
            if (running.isDone() || System.nanoTime() > deadline) {
                throw new AssertionError("the call never waited for the user's row");
            }
            Thread.onSpinWait();
        }
    }

    void setStatus(long userId, String status) {
        jdbc.update("UPDATE core.app_user SET status = ? WHERE id = ?", status, userId);
    }

    String status(long userId) {
        return jdbc.queryForObject("SELECT status FROM core.app_user WHERE id = ?", String.class, userId);
    }

    String storedHash(long userId) {
        return jdbc.queryForObject("SELECT password_hash FROM core.user_credential WHERE user_id = ?", String.class,
            userId);
    }

    int failedAttempts(long userId) {
        return jdbc.queryForObject("SELECT failed_attempts FROM core.user_credential WHERE user_id = ?",
            Integer.class, userId);
    }

    HttpResponse<String> send(String method, String path, String body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> post(String path, Map<String, String> body) throws Exception {
        return send("POST", path, JSON.writeValueAsString(body));
    }

    HttpResponse<String> login(String username, String password) throws Exception {
        return post(LOGIN, Map.of("username", username, "password", password));
    }

    HttpResponse<String> refresh(String refreshToken) throws Exception {
        return post(REFRESH, Map.of("refreshToken", refreshToken));
    }

    /** The session of a sign-in that must succeed. */
    JsonNode signIn(Account account) throws Exception {
        HttpResponse<String> response = login(account.username(), account.password());
        if (response.statusCode() != 200) {
            throw new AssertionError("sign-in answered " + response.statusCode());
        }
        return json(response);
    }

    HttpResponse<String> getAs(String path, JsonNode session) throws Exception {
        return send("GET", path, null, "Authorization", "Bearer " + session.get("accessToken").asString());
    }

    int probe(JsonNode session) throws Exception {
        return getAs(SIGNED_IN_PROBE, session).statusCode();
    }

    static String refreshToken(JsonNode session) {
        return session.get("refreshToken").asString();
    }

    static JsonNode json(HttpResponse<String> response) {
        return json(response.body());
    }

    static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    /** Audit rows about this user, oldest first. */
    List<Map<String, Object>> auditRows(long userId) {
        return jdbc.queryForList("SELECT action, user_id, details::text AS details FROM audit.audit_event "
            + "WHERE entity = 'user' AND entity_id = ? ORDER BY id", String.valueOf(userId));
    }

    List<Object> actions(long userId) {
        return auditRows(userId).stream().map(row -> row.get("action")).toList();
    }
}
