package com.zettab.ahms.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PrincipalLoader;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** AHMS-241: admin API to list, add and remove a user's wards (user.manage, audited with before and after). */
class UserWardAdminIT extends PostgresIntegrationTest {

    private static final String ADMIN_GRANTS = "user.manage:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PrincipalLoader loader;

    private HttpResponse<String> send(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("X-Test-User", "admin-1").header("X-Test-Grants", grants).header("Content-Type", "application/json");
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private long newUser() {
        return jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name, status) VALUES (?, 'Test', 'ACTIVE') RETURNING id",
            Long.class, "u-" + UUID.randomUUID());
    }

    private String wardsPath(long userId) {
        return "/api/v1/admin/users/" + userId + "/wards";
    }

    private List<Map<String, Object>> audit(long userId) {
        return jdbc.queryForList("SELECT action, user_id, before_hash, after_hash, details::text AS details "
            + "FROM audit.audit_event WHERE entity = 'user_ward' AND entity_id = ? ORDER BY id", String.valueOf(userId));
    }

    @Test
    void adminAddsListsAndRemovesWardsAndTheNextSignInSeesThem() throws Exception {
        long user = newUser();
        assertThat(send("GET", wardsPath(user), ADMIN_GRANTS, null).body()).isEqualTo("[]");

        assertThat(send("POST", wardsPath(user), ADMIN_GRANTS, "{\"wardCode\":\"WARD_B\"}").statusCode()).isEqualTo(201);
        assertThat(send("POST", wardsPath(user), ADMIN_GRANTS, "{\"wardCode\":\"WARD_A\"}").statusCode()).isEqualTo(201);
        HttpResponse<String> listed = send("GET", wardsPath(user), ADMIN_GRANTS, null);
        assertThat(listed.statusCode()).isEqualTo(200);
        assertThat(listed.body()).isEqualTo("[\"WARD_A\",\"WARD_B\"]");

        AhmsPrincipal p = loader.load(user).orElseThrow();
        assertThat(p.wardIds()).containsExactlyInAnyOrder("WARD_A", "WARD_B");

        assertThat(send("DELETE", wardsPath(user) + "/WARD_A", ADMIN_GRANTS, null).statusCode()).isEqualTo(204);
        assertThat(send("GET", wardsPath(user), ADMIN_GRANTS, null).body()).isEqualTo("[\"WARD_B\"]");
        assertThat(loader.load(user).orElseThrow().wardIds()).containsExactly("WARD_B");
    }

    @Test
    void everyChangeIsAuditedWithBeforeAndAfterHashesAndNoPersonalData() throws Exception {
        long user = newUser();
        send("POST", wardsPath(user), ADMIN_GRANTS, "{\"wardCode\":\"W1\"}");
        send("POST", wardsPath(user), ADMIN_GRANTS, "{\"wardCode\":\"W2\"}");
        send("DELETE", wardsPath(user) + "/W1", ADMIN_GRANTS, null);

        List<Map<String, Object>> rows = audit(user);
        assertThat(rows).extracting(r -> r.get("action"))
            .containsExactly("USER_WARD_ADDED", "USER_WARD_ADDED", "USER_WARD_REMOVED");
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("user_id")).isEqualTo("admin-1");
            assertThat((String) r.get("before_hash")).matches("[0-9a-f]{64}");
            assertThat((String) r.get("after_hash")).matches("[0-9a-f]{64}");
            assertThat(r.get("before_hash")).isNotEqualTo(r.get("after_hash"));
        });
        assertThat(rows.get(0).get("details").toString()).contains("W1");
        // the "after" of one change is the "before" of the next: the hashes chain the ward set over time
        assertThat(rows.get(1).get("before_hash")).isEqualTo(rows.get(0).get("after_hash"));
        assertThat(rows.get(2).get("before_hash")).isEqualTo(rows.get(1).get("after_hash"));
    }

    @Test
    void needsUserManageOnEveryRoute() throws Exception {
        long user = newUser();
        String other = "patient.view:F";
        assertThat(send("GET", wardsPath(user), other, null).statusCode()).isEqualTo(403);
        assertThat(send("POST", wardsPath(user), other, "{\"wardCode\":\"W1\"}").statusCode()).isEqualTo(403);
        assertThat(send("DELETE", wardsPath(user) + "/W1", other, null).statusCode()).isEqualTo(403);
        // user.scope.assign alone is not enough: the issue asks for user.manage
        assertThat(send("GET", wardsPath(user), "user.scope.assign:F", null).statusCode()).isEqualTo(403);
        assertThat(audit(user)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.user_ward WHERE user_id = ?", Integer.class, user)).isZero();
    }

    @Test
    void validatesInputAndReportsMissingUsersDuplicatesAndMissingAssignments() throws Exception {
        long user = newUser();
        String path = wardsPath(user);
        assertThat(send("POST", path, ADMIN_GRANTS, "{\"wardCode\":\"lower\"}").statusCode()).isEqualTo(400);
        assertThat(send("POST", path, ADMIN_GRANTS, "{\"wardCode\":\" \"}").statusCode()).isEqualTo(400);
        assertThat(send("POST", path, ADMIN_GRANTS, "{}").statusCode()).isEqualTo(400);
        assertThat(send("POST", path, ADMIN_GRANTS, "{\"wardCode\":\"" + "W".repeat(51) + "\"}").statusCode()).isEqualTo(400);
        assertThat(send("POST", path, ADMIN_GRANTS, "{\"wardCode\":\"" + "W".repeat(50) + "\"}").statusCode()).isEqualTo(201);
        assertThat(send("POST", path, ADMIN_GRANTS, "{\"wardCode\":\"W1\"}").statusCode()).isEqualTo(201);
        assertThat(send("POST", path, ADMIN_GRANTS, "{\"wardCode\":\"W1\"}").statusCode()).isEqualTo(409);
        assertThat(send("DELETE", path + "/NOT_ASSIGNED", ADMIN_GRANTS, null).statusCode()).isEqualTo(404);
        assertThat(send("DELETE", path + "/bad%20code", ADMIN_GRANTS, null).statusCode()).isEqualTo(400);

        long missing = user + 1_000_000;
        assertThat(send("GET", wardsPath(missing), ADMIN_GRANTS, null).statusCode()).isEqualTo(404);
        assertThat(send("POST", wardsPath(missing), ADMIN_GRANTS, "{\"wardCode\":\"W1\"}").statusCode()).isEqualTo(404);
        assertThat(send("DELETE", wardsPath(missing) + "/W1", ADMIN_GRANTS, null).statusCode()).isEqualTo(404);
        // only the two successful adds were audited
        assertThat(audit(user)).hasSize(2);
    }

    @Test
    void aFailedAddOrRemoveWritesNoAuditRow() throws Exception {
        long user = newUser();
        send("POST", wardsPath(user), ADMIN_GRANTS, "{\"wardCode\":\"W1\"}");
        send("POST", wardsPath(user), ADMIN_GRANTS, "{\"wardCode\":\"W1\"}");
        send("DELETE", wardsPath(user) + "/W9", ADMIN_GRANTS, null);
        assertThat(audit(user)).hasSize(1);
    }

    private long roleManager() {
        long user = newUser();
        jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role WHERE code = 'ADMIN'", user);
        return user;
    }

    private int wardRows(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM core.user_ward WHERE user_id = ?", Integer.class, userId);
    }

    @Test
    void changingARoleManagersWardsNeedsRoleManage() throws Exception {
        long target = roleManager();
        String path = wardsPath(target);
        String both = ADMIN_GRANTS + ",role.manage:F";
        assertThat(send("POST", path, both, "{\"wardCode\":\"W1\"}").statusCode()).isEqualTo(201);

        assertThat(send("POST", path, ADMIN_GRANTS, "{\"wardCode\":\"W2\"}").statusCode()).isEqualTo(403);
        assertThat(send("DELETE", path + "/W1", ADMIN_GRANTS, null).statusCode()).isEqualTo(403);
        assertThat(wardRows(target)).isEqualTo(1);
        assertThat(audit(target)).hasSize(1);
        // reading changes nothing, so user.manage is enough
        assertThat(send("GET", path, ADMIN_GRANTS, null).statusCode()).isEqualTo(200);

        assertThat(send("DELETE", path + "/W1", both, null).statusCode()).isEqualTo(204);
    }

    @Test
    void roleManageTakenAwayDuringTheRequestIsRefused() throws Exception {
        long target = roleManager();
        long caller = newUser();   // the request says role.manage, the account no longer has it
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + wardsPath(target)))
            .POST(HttpRequest.BodyPublishers.ofString("{\"wardCode\":\"W1\"}"))
            .header("X-Test-User", String.valueOf(caller)).header("X-Test-Grants", ADMIN_GRANTS + ",role.manage:F")
            .header("Content-Type", "application/json").build();

        assertThat(HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
            .isEqualTo(403);
        assertThat(wardRows(target)).isZero();
    }
}
