package com.zettab.ahms.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PrincipalLoader;
import com.zettab.ahms.security.ScopeLevel;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AHMS-141: role builder (role.manage) and store access per user (user.scope.assign). */
class RoleAdminIT extends PostgresIntegrationTest {

    private static final String ROLES = "/api/v1/admin/roles";
    private static final String SCOPES = "/api/v1/admin/store-scope";
    private static final String ADMIN = "role.manage:F,user.scope.assign:F";
    private final ObjectMapper json = new ObjectMapper();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PrincipalLoader loader;

    @Autowired
    TransactionTemplate transactions;

    /** Other tests expect exactly the default roles. */
    @AfterEach
    void removeCreatedRoles() {
        jdbc.update("DELETE FROM core.role WHERE code LIKE 'CUSTOM\\_%'");
    }

    private HttpResponse<String> send(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        if (grants != null) {
            b.header("X-Test-User", "admin-1").header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** A request by a real account, with the grants it had when the request started. */
    private HttpResponse<String> sendAs(long caller, String method, String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json")
            .header("X-Test-User", String.valueOf(caller)).header("X-Test-Grants", ADMIN).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String unique() {
        return "Role " + UUID.randomUUID();
    }

    private static String body(String name, String grants, String stores, long version) {
        return "{\"name\":\"" + name + "\",\"grants\":{" + grants + "},\"stores\":{" + stores + "},\"lockVersion\":"
            + version + "}";
    }

    private JsonNode create(String name, String grants, String stores) throws Exception {
        HttpResponse<String> response = send("POST", ROLES, ADMIN, body(name, grants, stores, 0));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return json.readTree(response.body());
    }

    private long newUser(long... roleIds) {
        long id = jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Test') RETURNING id",
            Long.class, "u-" + UUID.randomUUID());
        for (long roleId : roleIds) {
            jdbc.update("INSERT INTO core.user_role (user_id, role_id) VALUES (?, ?)", id, roleId);
        }
        return id;
    }

    private long roleId(String code) {
        return jdbc.queryForObject("SELECT id FROM core.role WHERE code = ?", Long.class, code);
    }

    private JsonNode role(long id) throws Exception {
        for (JsonNode role : json.readTree(send("GET", ROLES, ADMIN, null).body())) {
            if (role.get("id").asLong() == id) {
                return role;
            }
        }
        throw new AssertionError("role " + id + " is not listed");
    }

    @Test
    void aUserWithANewRoleGetsExactlyItsPermissionsAndStores() throws Exception {
        JsonNode created = create("Senior pharmacist " + UUID.randomUUID(),
            "\"pharmacy.dispense\":\"FULL\",\"patient.view\":\"LIMITED\"", "\"S1\":\"VIEW\",\"S2\":\"NONE\"");

        AhmsPrincipal user = loader.load(newUser(created.get("id").asLong())).orElseThrow();

        assertThat(user.grants()).isEqualTo(Map.of("pharmacy.dispense", false, "patient.view", true));
        assertThat(user.storeScope()).isEqualTo(Map.of("S1", ScopeLevel.VIEW));
    }

    @Test
    void aChangeToARoleAppliesAtTheUsersNextRequestAndIsAuditedBeforeAndAfter() throws Exception {
        String name = unique();
        long id = create(name, "\"audit.view\":\"FULL\"", "").get("id").asLong();
        long user = newUser(id);

        HttpResponse<String> updated = send("PUT", ROLES + "/" + id, ADMIN,
            body(name, "\"settings.edit\":\"FULL\"", "\"S2\":\"FULL\"", 0));

        assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
        assertThat(loader.load(user).orElseThrow().grants()).containsOnlyKeys("settings.edit");
        assertThat(loader.load(user).orElseThrow().levelAt("S2")).isEqualTo(ScopeLevel.FULL);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT action, details ->> 'before' AS before, "
            + "details ->> 'after' AS after FROM audit.audit_event WHERE entity = 'role' AND entity_id = ? ORDER BY id",
            String.valueOf(id));
        assertThat(rows).extracting(r -> r.get("action")).containsExactly("ROLE_CREATED", "ROLE_CHANGED");
        assertThat((String) rows.get(1).get("before")).contains("audit.view:FULL");
        assertThat((String) rows.get(1).get("after")).contains("settings.edit:FULL", "S2:FULL");
    }

    @Test
    void theHigherOfTheRoleAndTheUsersOwnStoreLevelWins() throws Exception {
        long id = create(unique(), "\"audit.view\":\"FULL\"", "\"S1\":\"VIEW\",\"S2\":\"FULL\"").get("id").asLong();
        long user = newUser(id);

        HttpResponse<String> saved = send("PATCH", SCOPES + "/" + user, ADMIN,
            "{\"stores\":{\"S1\":\"FULL\",\"S2\":\"VIEW\"}}");

        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(loader.load(user).orElseThrow().storeScope())
            .isEqualTo(Map.of("S1", ScopeLevel.FULL, "S2", ScopeLevel.FULL));
        JsonNode view = json.readTree(saved.body());
        assertThat(view.get("own").get("S2").asString()).isEqualTo("VIEW");
        assertThat(view.get("fromRoles").get("S2").asString()).isEqualTo("FULL");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'STORE_SCOPE_CHANGED' "
            + "AND entity_id = ? AND details ->> 'before' IS NOT NULL", Integer.class, String.valueOf(user))).isOne();
    }

    @Test
    void aChangeToOneStoreLeavesTheOtherAsItIs() throws Exception {
        long user = newUser();
        send("PATCH", SCOPES + "/" + user, ADMIN, "{\"stores\":{\"S1\":\"FULL\",\"S2\":\"VIEW\"}}");
        send("PATCH", SCOPES + "/" + user, ADMIN, "{\"stores\":{\"S1\":\"NONE\"}}");
        // A page that still shows S1 as FULL changes S2 only, so it cannot give S1 back.
        send("PATCH", SCOPES + "/" + user, ADMIN, "{\"stores\":{\"S2\":\"FULL\"}}");

        assertThat(loader.load(user).orElseThrow().storeScope()).isEqualTo(Map.of("S2", ScopeLevel.FULL));
    }

    private int storeRows(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM core.user_store_scope WHERE user_id = ?", Integer.class,
            userId);
    }

    @Test
    void changingARoleManagersStoresNeedsRoleManage() throws Exception {
        long target = newUser(roleId("ADMIN"));
        String body = "{\"stores\":{\"S1\":\"FULL\"}}";

        assertThat(send("PATCH", SCOPES + "/" + target, "user.scope.assign:F", body).statusCode()).isEqualTo(403);
        assertThat(storeRows(target)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'STORE_SCOPE_CHANGED' "
            + "AND entity_id = ?", Integer.class, String.valueOf(target))).isZero();

        assertThat(send("PATCH", SCOPES + "/" + target, ADMIN, body).statusCode()).isEqualTo(200);
        assertThat(storeRows(target)).isOne();
    }

    @Test
    void roleManageTakenAwayDuringAStoreChangeIsRefused() throws Exception {
        long target = newUser(roleId("ADMIN"));
        long caller = newUser();   // the request says role.manage, the account no longer has it
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + SCOPES + "/" + target))
            .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"stores\":{\"S1\":\"FULL\"}}"))
            .header("X-Test-User", String.valueOf(caller)).header("X-Test-Grants", ADMIN)
            .header("Content-Type", "application/json").build();

        assertThat(HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
            .isEqualTo(403);
        assertThat(storeRows(target)).isZero();
    }

    @Test
    void refusesABadStoreChange() throws Exception {
        long user = newUser();
        for (String bad : List.of("{}", "{\"stores\":{\"S3\":\"VIEW\"}}", "{\"stores\":{\"S1\":null}}",
            "{\"stores\":{\"S1\":\"ALL\"}}")) {
            assertThat(send("PATCH", SCOPES + "/" + user, ADMIN, bad).statusCode()).as(bad).isEqualTo(400);
        }
    }

    @Test
    void theAuditRowHoldsNoRoleName() throws Exception {
        String name = unique();
        long id = create(name, "\"audit.view\":\"FULL\"", "").get("id").asLong();
        send("PUT", ROLES + "/" + id, ADMIN, body(name + " x", "\"audit.view\":\"FULL\"", "", 0));

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT details::text AS details, "
            + "details ->> 'renamed' AS renamed FROM audit.audit_event WHERE entity = 'role' AND entity_id = ? "
            + "ORDER BY id", String.valueOf(id));
        assertThat(rows).allSatisfy(r -> assertThat((String) r.get("details")).doesNotContain(name));
        assertThat(rows.get(1).get("renamed")).isEqualTo("true");
    }

    @Test
    void theScopeListShowsUsersWithTheirOwnAndRoleLevels() throws Exception {
        long user = newUser(roleId("STORE1_KEEPER"));

        JsonNode page = json.readTree(send("GET", SCOPES + "?size=100", ADMIN, null).body());

        assertThat(page.get("totalItems").asLong()).isPositive();
        long pages = page.get("totalPages").asLong();
        JsonNode found = null;
        for (long p = 0; p < pages && found == null; p++) {
            for (JsonNode item : json.readTree(send("GET", SCOPES + "?size=100&page=" + p, ADMIN, null).body()).get("items")) {
                if (item.get("userId").asLong() == user) {
                    found = item;
                }
            }
        }
        assertThat(found).isNotNull();
        assertThat(found.get("fromRoles").get("S1").asString()).isEqualTo("FULL");
        assertThat(found.get("own").get("S1").asString()).isEqualTo("NONE");
    }

    @Test
    void theDefaultRolesCarryTheirDataScope() throws Exception {
        JsonNode keeper = role(roleId("STORE1_KEEPER"));
        assertThat(keeper.get("canSee").asString()).startsWith("Store 1 items");
        assertThat(keeper.get("cannotSee").asString()).startsWith("Store 2");
        assertThat(keeper.get("stores").get("S1").asString()).isEqualTo("FULL");
        assertThat(role(roleId("ADMIN")).get("stores").get("S2").asString()).isEqualTo("VIEW");
    }

    @Test
    void theCatalogueListsEveryPermissionWithItsArea() throws Exception {
        JsonNode list = json.readTree(send("GET", ROLES + "/permissions", ADMIN, null).body());
        assertThat(list.size()).isEqualTo(
            jdbc.queryForObject("SELECT count(*) FROM core.permission", Integer.class));
        assertThat(list.get(0).get("area").asString()).isNotBlank();
    }

    @Test
    void refusesABadRole() throws Exception {
        String grant = "\"audit.view\":\"FULL\"";
        for (String bad : List.of(
            body("ab", grant, "", 0),
            body("   ", grant, "", 0),
            body("x".repeat(101), grant, "", 0),
            body(unique(), "", "", 0),
            body(unique(), "\"no.such.key\":\"FULL\"", "", 0),
            body(unique(), "\"audit.view\":\"SOME\"", "", 0),
            body(unique(), "\"audit.view\":null", "", 0),
            body(unique(), grant, "\"S3\":\"VIEW\"", 0),
            body(unique(), grant, "\"S1\":null", 0),
            "{}")) {
            assertThat(send("POST", ROLES, ADMIN, bad).statusCode()).as(bad).isEqualTo(400);
        }
    }

    @Test
    void refusesATakenNameAndAStaleVersion() throws Exception {
        String name = unique();
        long id = create(name, "\"audit.view\":\"FULL\"", "").get("id").asLong();

        HttpResponse<String> taken = send("POST", ROLES, ADMIN,
            body(name.toUpperCase(), "\"audit.view\":\"FULL\"", "", 0));
        assertThat(taken.statusCode()).isEqualTo(400);
        assertThat(taken.body()).contains("validation.NameTaken");
        assertThat(send("POST", ROLES, ADMIN, body("ab", "\"audit.view\":\"FULL\"", "", 0)).body())
            .contains("validation.TooShort");
        assertThat(send("PUT", ROLES + "/" + id, ADMIN, body(name, "\"audit.view\":\"FULL\"", "", 7)).statusCode())
            .isEqualTo(409);
        assertThat(send("PUT", ROLES + "/999999", ADMIN, body(unique(), "\"audit.view\":\"FULL\"", "", 0)).statusCode())
            .isEqualTo(404);
        assertThat(send("PATCH", SCOPES + "/999999", ADMIN, "{\"stores\":{}}").statusCode()).isEqualTo(404);
    }

    @Test
    void theAdminRoleCannotLoseRoleAndUserManagement() throws Exception {
        long id = roleId("ADMIN");
        JsonNode admin = role(id);

        HttpResponse<String> response = send("PUT", ROLES + "/" + id, ADMIN, body(admin.get("name").asString(),
            "\"role.manage\":\"FULL\",\"user.manage\":\"LIMITED\",\"user.scope.assign\":\"FULL\"", "",
            admin.get("lockVersion").asLong()));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("validation.AdminMustKeep");
    }

    @Test
    void needsASignInAndTheRightPermission() throws Exception {
        String body = body(unique(), "\"audit.view\":\"FULL\"", "", 0);
        assertThat(send("GET", ROLES, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", ROLES, "user.scope.assign:F", null).statusCode()).isEqualTo(403);
        assertThat(send("POST", ROLES, "user.manage:F", body).statusCode()).isEqualTo(403);
        assertThat(send("PUT", ROLES + "/1", "user.manage:F", body).statusCode()).isEqualTo(403);
        assertThat(send("GET", SCOPES, "role.manage:F", null).statusCode()).isEqualTo(403);
        assertThat(send("PATCH", SCOPES + "/1", "role.manage:F", "{\"stores\":{}}").statusCode()).isEqualTo(403);
    }

    @Test
    void makingARoleManageRolesCancelsOpenLinksForItsUsers() throws Exception {
        String name = unique();
        long id = create(name, "\"audit.view\":\"FULL\"", "").get("id").asLong();
        long user = newUser(id);
        jdbc.update("INSERT INTO core.password_reset (user_id, token_hash, created_by, created_at, expires_at) "
            + "VALUES (?, ?, 'someone', now(), now() + interval '1 hour')", user,
            (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "").substring(0, 64));

        assertThat(send("PUT", ROLES + "/" + id, ADMIN,
            body(name, "\"role.manage\":\"FULL\"", "", 0)).statusCode()).isEqualTo(200);

        assertThat(jdbc.queryForObject("SELECT cancelled_at IS NOT NULL FROM core.password_reset WHERE user_id = ?",
            Boolean.class, user)).isTrue();
    }

    /** Runs the call while this test holds a lock, and lets the change be made once the call is waiting for it. */
    private HttpResponse<String> whileHolding(String lockSql, Callable<HttpResponse<String>> call, Runnable change)
            throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<HttpResponse<String>> result = transactions.execute(status -> {
                jdbc.query(lockSql, rs -> { });
                Future<HttpResponse<String>> running = pool.submit(call);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_locks WHERE "
                        + "NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid)))", Boolean.class))) {
                    assertThat(running.isDone() || System.nanoTime() > deadline).as("the call waits").isFalse();
                    Thread.onSpinWait();
                }
                change.run();
                return running;
            });
            return result.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aRoleEditWaitsForAUserChangeInProgress() throws Exception {
        String name = unique();
        long id = create(name, "\"audit.view\":\"FULL\"", "").get("id").asLong();

        HttpResponse<String> response = whileHolding("SELECT pg_advisory_xact_lock(1370001)",
            () -> send("PUT", ROLES + "/" + id, ADMIN, body(name, "\"audit.view\":\"FULL\"", "", 0)), () -> { });

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void aRoleCreationWaitsForAUserChangeInProgress() throws Exception {
        HttpResponse<String> response = whileHolding("SELECT pg_advisory_xact_lock(1370001)",
            () -> send("POST", ROLES, ADMIN, body(unique(), "\"audit.view\":\"FULL\"", "", 0)), () -> { });

        assertThat(response.statusCode()).isEqualTo(201);
    }

    /** AHMS-292: the caller is checked after the wait, not before it. */
    @Test
    void aCallerDisabledWhileARoleChangeWaitsIsRefused() throws Exception {
        String name = unique();
        long id = create(name, "\"audit.view\":\"FULL\"", "").get("id").asLong();
        String added = unique();

        assertRefusedWhenDisabledMeanwhile("POST", ROLES, body(added, "\"audit.view\":\"FULL\"", "", 0));
        assertRefusedWhenDisabledMeanwhile("PUT", ROLES + "/" + id,
            body(name, "\"settings.edit\":\"FULL\"", "", 0));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.role WHERE name = ?", Integer.class, added)).isZero();
        assertThat(role(id).get("grants").has("audit.view")).isTrue();
    }

    private void assertRefusedWhenDisabledMeanwhile(String method, String path, String body) throws Exception {
        long caller = newUser(roleId("ADMIN"));
        try {
            HttpResponse<String> response = whileHolding("SELECT pg_advisory_xact_lock(1370001)",
                () -> sendAs(caller, method, path, body), () -> jdbc.update("UPDATE core.app_user "
                    + "SET status = 'DISABLED', disabled_reason = 'LONG_LEAVE' WHERE id = ?", caller));
            assertThat(response.statusCode()).as(method).isEqualTo(403);
        } finally {
            jdbc.update("DELETE FROM core.user_role WHERE user_id = ?", caller);
        }
    }

    @Test
    void aLinkBeingMadeWhileARoleStartsManagingRolesIsCancelled() throws Exception {
        String name = unique();
        long id = create(name, "\"audit.view\":\"FULL\"", "").get("id").asLong();
        long user = newUser(id);
        String hash = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "").substring(0, 64);

        HttpResponse<String> response = whileHolding(
            "SELECT id FROM core.app_user WHERE id = " + user + " FOR NO KEY UPDATE",
            () -> send("PUT", ROLES + "/" + id, ADMIN, body(name, "\"role.manage\":\"FULL\"", "", 0)),
            () -> jdbc.update("INSERT INTO core.password_reset (user_id, token_hash, created_by, created_at, "
                + "expires_at) VALUES (?, ?, 'someone', now(), now() + interval '1 hour')", user, hash));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT cancelled_at IS NOT NULL FROM core.password_reset WHERE user_id = ?",
            Boolean.class, user)).isTrue();
    }
}
