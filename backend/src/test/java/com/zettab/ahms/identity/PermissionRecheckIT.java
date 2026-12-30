package com.zettab.ahms.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * AHMS-287: a change to a user checks the caller's account again once it holds the lock, so a permission taken away
 * (or an account disabled) while the request waited is refused. Here the request's grants claim more than the account
 * holds, which is what a request that started before the change looks like.
 */
class PermissionRecheckIT extends PostgresIntegrationTest {

    private static final String USERS = "/api/v1/admin/users";
    private static final String ROLES = "/api/v1/admin/roles";
    private static final String SCOPES = "/api/v1/admin/store-scope";
    private static final String CLAIMED = "user.manage:F,user.scope.assign:F,role.manage:F";
    private static final String DOMAIN = "@recheck.test";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @AfterEach
    void takeTestRolesAway() {
        jdbc.update("DELETE FROM core.user_role WHERE user_id IN "
            + "(SELECT id FROM core.app_user WHERE email LIKE ?)", "%" + DOMAIN);
        jdbc.update("DELETE FROM core.role WHERE code LIKE 'IT\\_RECHECK\\_%'");
    }

    private int send(String method, String path, long caller, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json")
            .header("X-Test-User", String.valueOf(caller)).header("X-Test-Grants", CLAIMED).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private long roleId(String code) {
        return jdbc.queryForObject("SELECT id FROM core.role WHERE code = ?", Long.class, code);
    }

    private long user(long... roleIds) {
        String email = "u-" + UUID.randomUUID() + DOMAIN;
        long id = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name, email) "
            + "VALUES (?, 'Test', ?) RETURNING id", Long.class, email, email);
        for (long roleId : roleIds) {
            jdbc.update("INSERT INTO core.user_role (user_id, role_id) VALUES (?, ?)", id, roleId);
        }
        return id;
    }

    /** May manage users and assign access, but not roles. */
    private long userManager() {
        long role = jdbc.queryForObject("INSERT INTO core.role (code, name) VALUES (?, ?) RETURNING id", Long.class,
            "IT_RECHECK_" + UUID.randomUUID().toString().replace("-", "").toUpperCase(), UUID.randomUUID().toString());
        jdbc.update("INSERT INTO core.role_permission (role_id, permission_id) SELECT ?, id FROM core.permission "
            + "WHERE key IN ('user.manage', 'user.scope.assign')", role);
        return user(role);
    }

    private static String roles(long... ids) {
        return "{\"roleIds\":" + java.util.Arrays.toString(ids) + ",\"reason\":\"New duties\"}";
    }

    private String snapshot(long target) {
        return jdbc.queryForObject("SELECT concat_ws('|', u.status, "
            + "(SELECT string_agg(role_id::text, ',' ORDER BY role_id) FROM core.user_role WHERE user_id = u.id), "
            + "(SELECT string_agg(ward_code, ',' ORDER BY ward_code) FROM core.user_ward WHERE user_id = u.id), "
            + "(SELECT string_agg(location_code || level, ',' ORDER BY location_code) FROM core.user_store_scope "
            + "WHERE user_id = u.id)) FROM core.app_user u WHERE u.id = ?", String.class, target);
    }

    /** Every change to a user, by a caller whose account no longer holds the endpoint's permission. */
    private void assertEveryChangeIsRefused(long caller) throws Exception {
        long target = user(roleId("NURSE"));
        jdbc.update("INSERT INTO core.user_ward (user_id, ward_code) VALUES (?, 'W1')", target);
        long disabled = user(roleId("NURSE"));
        jdbc.update("UPDATE core.app_user SET status = 'DISABLED', disabled_reason = 'LONG_LEAVE' WHERE id = ?",
            disabled);
        String before = snapshot(target);
        String beforeDisabled = snapshot(disabled);
        long users = jdbc.queryForObject("SELECT count(*) FROM core.app_user", Long.class);
        String added = "{\"name\":\"Test Person\",\"email\":\"u-" + UUID.randomUUID() + DOMAIN + "\",\"roleIds\":["
            + roleId("NURSE") + "]}";

        assertThat(send("POST", USERS, caller, added)).as("add").isEqualTo(403);
        assertThat(send("PUT", USERS + "/" + target + "/roles", caller, roles(roleId("CASHIER"))))
            .as("roles").isEqualTo(403);
        assertThat(send("POST", USERS + "/" + target + "/disable", caller, "{\"reason\":\"LONG_LEAVE\"}"))
            .as("disable").isEqualTo(403);
        assertThat(send("POST", USERS + "/" + disabled + "/enable", caller, null)).as("enable").isEqualTo(403);
        assertThat(send("POST", USERS + "/" + target + "/wards", caller, "{\"wardCode\":\"W2\"}"))
            .as("add ward").isEqualTo(403);
        assertThat(send("DELETE", USERS + "/" + target + "/wards/W1", caller, null))
            .as("remove ward").isEqualTo(403);
        assertThat(send("PATCH", SCOPES + "/" + target, caller, "{\"stores\":{\"S1\":\"FULL\"}}"))
            .as("stores").isEqualTo(403);

        assertThat(snapshot(target)).isEqualTo(before);
        assertThat(snapshot(disabled)).isEqualTo(beforeDisabled);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.app_user", Long.class)).isEqualTo(users);
    }

    @Test
    void aCallerWhoLostThePermissionWhileWaitingChangesNothing() throws Exception {
        assertEveryChangeIsRefused(user());
    }

    @Test
    void aCallerDisabledWhileWaitingChangesNothing() throws Exception {
        long caller = user(roleId("ADMIN"));
        jdbc.update("UPDATE core.app_user SET status = 'DISABLED', disabled_reason = 'LONG_LEAVE' WHERE id = ?",
            caller);

        assertEveryChangeIsRefused(caller);
    }

    @Test
    void aCallerWhoLostRoleManageCannotTouchARoleManagerOrGiveThatRole() throws Exception {
        long caller = userManager();
        long manager = user(roleId("ADMIN"));
        long disabledManager = user(roleId("ADMIN"));
        jdbc.update("UPDATE core.app_user SET status = 'DISABLED', disabled_reason = 'LONG_LEAVE' WHERE id = ?",
            disabledManager);
        long nurse = user(roleId("NURSE"));
        String before = snapshot(manager) + snapshot(disabledManager) + snapshot(nurse);

        assertThat(send("PUT", USERS + "/" + manager + "/roles", caller, roles(roleId("NURSE"))))
            .as("roles").isEqualTo(403);
        assertThat(send("POST", USERS + "/" + manager + "/disable", caller, "{\"reason\":\"LONG_LEAVE\"}"))
            .as("disable").isEqualTo(403);
        assertThat(send("POST", USERS + "/" + disabledManager + "/enable", caller, null)).as("enable").isEqualTo(403);
        assertThat(send("PUT", USERS + "/" + nurse + "/roles", caller, roles(roleId("ADMIN"))))
            .as("give").isEqualTo(403);

        assertThat(snapshot(manager) + snapshot(disabledManager) + snapshot(nurse)).isEqualTo(before);
    }

    /** AHMS-292: creating and editing roles check the caller again too. */
    @Test
    void aCallerWithoutRoleManageAnyMoreNeitherCreatesNorEditsARole() throws Exception {
        assertNoRoleChange(userManager());
    }

    @Test
    void aDisabledCallerNeitherCreatesNorEditsARole() throws Exception {
        long caller = user(roleId("ADMIN"));
        jdbc.update("UPDATE core.app_user SET status = 'DISABLED', disabled_reason = 'LONG_LEAVE' WHERE id = ?",
            caller);

        assertNoRoleChange(caller);
    }

    private void assertNoRoleChange(long caller) throws Exception {
        long target = roleId(roleCode(userManager()));
        String before = roleSnapshot(target);
        long roles = jdbc.queryForObject("SELECT count(*) FROM core.role", Long.class);
        String name = "Recheck " + UUID.randomUUID();

        assertThat(send("POST", ROLES, caller, "{\"name\":\"" + name + "\",\"grants\":{\"audit.view\":\"FULL\"},\"stores\":{},\"lockVersion\":0}"))
            .as("create").isEqualTo(403);
        assertThat(send("PUT", ROLES + "/" + target, caller,
            "{\"name\":\"" + name + "\",\"grants\":{\"role.manage\":\"FULL\"},\"stores\":{},\"lockVersion\":0}"))
            .as("edit").isEqualTo(403);

        assertThat(roleSnapshot(target)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.role", Long.class)).isEqualTo(roles);
    }

    private String roleCode(long userId) {
        return jdbc.queryForObject("SELECT r.code FROM core.role r JOIN core.user_role ur ON ur.role_id = r.id "
            + "WHERE ur.user_id = ?", String.class, userId);
    }

    private String roleSnapshot(long role) {
        return jdbc.queryForObject("SELECT concat_ws('|', name, lock_version, (SELECT string_agg(permission_id::text, "
            + "',' ORDER BY permission_id) FROM core.role_permission WHERE role_id = r.id)) FROM core.role r "
            + "WHERE id = ?", String.class, role);
    }

    @Test
    void aCallerWhoLostRoleManageCannotChangeTheirOwnRoles() throws Exception {
        long caller = userManager();
        String before = snapshot(caller);

        assertThat(send("PUT", USERS + "/" + caller + "/roles", caller, roles(roleId("NURSE")))).isEqualTo(403);
        assertThat(snapshot(caller)).isEqualTo(before);
    }
}
