package com.zettab.ahms.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AHMS-137: user administration (user.manage) and its guards. */
class UserAdminIT extends PostgresIntegrationTest {

    private static final String USERS = "/api/v1/admin/users";
    private static final String MANAGER = "user.manage:F,user.scope.assign:F";
    private static final String ADMIN = "user.manage:F,user.scope.assign:F,role.manage:F";
    private static final String DOMAIN = "@ahms137.test";
    /** A caller of the test sign-in who has no account. */
    private static final long NOT_STORED = 999_999_999L;
    private final ObjectMapper json = new ObjectMapper();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    /** Users stay (their history cannot be deleted), but no test admin may stay an admin for other tests. */
    @AfterEach
    void takeTestRolesAway() {
        jdbc.update("DELETE FROM core.user_role WHERE user_id IN "
            + "(SELECT id FROM core.app_user WHERE email LIKE ?)", "%" + DOMAIN);
    }

    private HttpResponse<String> send(String method, String path, String actor, String grants, String body)
            throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        if (grants != null) {
            b.header("X-Test-User", actor).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> send(String method, String path, String grants, String body) throws Exception {
        return send(method, path, "admin-1", grants, body);
    }

    private static String email() {
        return "u-" + UUID.randomUUID() + DOMAIN;
    }

    private long roleId(String code) {
        return jdbc.queryForObject("SELECT id FROM core.role WHERE code = ?", Long.class, code);
    }

    private static String newUser(String name, String email, long... roles) {
        return "{\"name\":\"" + name + "\",\"email\":\"" + email + "\",\"roleIds\":" + java.util.Arrays.toString(roles)
            + "}";
    }

    private long add(String... roles) throws Exception {
        long[] ids = java.util.Arrays.stream(roles).mapToLong(this::roleId).toArray();
        HttpResponse<String> response = send("POST", USERS, ADMIN, newUser("Test Person", email(), ids));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return json.readTree(response.body()).get("user").get("id").asLong();
    }

    /** A password makes an added user a usable one. */
    private void givePassword(long userId) {
        jdbc.update("INSERT INTO core.user_credential (user_id, password_hash, password_changed_at) "
            + "VALUES (?, 'x', now())", userId);
    }

    private HttpResponse<String> changeRoles(long userId, String grants, String reason, String... roles)
            throws Exception {
        long[] ids = java.util.Arrays.stream(roles).mapToLong(this::roleId).toArray();
        return send("PUT", USERS + "/" + userId + "/roles", grants,
            "{\"roleIds\":" + java.util.Arrays.toString(ids) + ",\"reason\":\"" + reason + "\"}");
    }

    /** These grants plus the role's, for a caller without role.manage who acts on its holder (AHMS-289). */
    private String covering(String grants, String role) {
        return grants + "," + String.join(",", jdbc.queryForList("SELECT p.key || CASE WHEN rp.limited THEN ':L' "
            + "ELSE ':F' END FROM core.role r JOIN core.role_permission rp ON rp.role_id = r.id "
            + "JOIN core.permission p ON p.id = rp.permission_id WHERE r.code = ?", String.class, role));
    }

    private HttpResponse<String> disable(long userId, String grants, String reason) throws Exception {
        return send("POST", USERS + "/" + userId + "/disable", grants, "{\"reason\":\"" + reason + "\"}");
    }

    private JsonNode listed(long userId) throws Exception {
        for (int page = 0;; page++) {
            JsonNode body = json.readTree(send("GET", USERS + "?size=100&page=" + page, MANAGER, null).body());
            for (JsonNode user : body.get("items")) {
                if (user.get("id").asLong() == userId) {
                    return user;
                }
            }
            assertThat(page + 1).isLessThan(body.get("totalPages").asInt());
        }
    }

    private List<String> auditDetails(long userId, String action) {
        return jdbc.queryForList("SELECT details::text FROM audit.audit_event WHERE entity = 'user' "
            + "AND entity_id = ? AND action = ?", String.class, String.valueOf(userId), action);
    }

    @Test
    void anAddedUserIsInvitedWithOneLinkAndListedWithTheirRoles() throws Exception {
        String email = email();
        HttpResponse<String> response = send("POST", USERS, MANAGER,
            newUser("Nimal Perera", email.toUpperCase(), roleId("RECEPTION")));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        JsonNode created = json.readTree(response.body());
        assertThat(created.get("link").get("token").asString()).isNotBlank();
        long id = created.get("user").get("id").asLong();
        JsonNode user = listed(id);
        assertThat(user.get("email").asString()).isEqualTo(email);
        assertThat(user.get("username").asString()).isEqualTo(email);
        assertThat(user.get("status").asString()).isEqualTo("INVITED");
        assertThat(user.get("roles").get(0).get("code").asString()).isEqualTo("RECEPTION");
        assertThat(auditDetails(id, "USER_ADDED")).singleElement().asString()
            .contains(String.valueOf(roleId("RECEPTION"))).doesNotContain(email).doesNotContain("Nimal");
        assertThat(auditDetails(id, "PASSWORD_RESET_LINK_CREATED")).hasSize(1);
    }

    @Test
    void anEmailInUseIsRefused() throws Exception {
        String email = email();
        String body = newUser("Nimal Perera", email, roleId("RECEPTION"));
        assertThat(send("POST", USERS, MANAGER, body).statusCode()).isEqualTo(201);

        HttpResponse<String> again = send("POST", USERS, MANAGER, body.replace(email, email.toUpperCase()));

        assertThat(again.statusCode()).isEqualTo(400);
        assertThat(again.body()).contains("validation.EmailTaken");
    }

    @Test
    void aNewUserNeedsAFourCharacterNameAnEmailAndAKnownRole() throws Exception {
        long role = roleId("RECEPTION");

        assertThat(send("POST", USERS, MANAGER, newUser(" abc ", email(), role)).body()).contains("validation.TooShort");
        assertThat(send("POST", USERS, MANAGER, newUser("Nimal", "nimal@nowhere", role)).body())
            .contains("validation.Email");
        assertThat(send("POST", USERS, MANAGER, newUser("Nimal", email())).body()).contains("validation.NotEmpty");
        assertThat(send("POST", USERS, MANAGER, newUser("Nimal", email(), 999999)).body())
            .contains("validation.UnknownCode");
    }

    @Test
    void theListFiltersByRoleAndStatus() throws Exception {
        long nurse = add("NURSE");
        long cashier = add("CASHIER");
        disable(cashier, MANAGER, "LONG_LEAVE");

        String byRole = send("GET", USERS + "?size=100&role=" + roleId("NURSE"), MANAGER, null).body();
        assertThat(byRole).contains("\"id\":" + nurse + ",").doesNotContain("\"id\":" + cashier + ",");
        JsonNode disabled = json.readTree(send("GET", USERS + "?size=100&status=DISABLED", MANAGER, null).body());
        assertThat(disabled.get("items")).allSatisfy(u -> assertThat(u.get("status").asString()).isEqualTo("DISABLED"));
        assertThat(send("GET", USERS + "?status=GONE", MANAGER, null).statusCode()).isEqualTo(400);
    }

    @Test
    void theSummaryCountsUsableUsersDisabledOnesAndAdmins() throws Exception {
        String manager = covering(MANAGER, "NURSE");
        JsonNode before = json.readTree(send("GET", USERS + "/summary", manager, null).body());
        givePassword(add("ADMIN"));
        disable(add("NURSE"), manager, "LONG_LEAVE");

        JsonNode after = json.readTree(send("GET", USERS + "/summary", manager, null).body());

        assertThat(after.get("total").asInt()).isEqualTo(before.get("total").asInt() + 2);
        assertThat(after.get("active").asInt()).isEqualTo(before.get("active").asInt() + 1);
        assertThat(after.get("admins").asInt()).isEqualTo(before.get("admins").asInt() + 1);
        assertThat(after.get("disabled").asInt()).isEqualTo(before.get("disabled").asInt() + 1);
        assertThat(after.get("twoStepPercent").asInt()).isBetween(0, 100);
    }

    @Test
    void theRolesToChooseFromSayWhichNeedRoleManage() throws Exception {
        JsonNode roles = json.readTree(send("GET", USERS + "/roles", MANAGER, null).body());

        assertThat(roles).anySatisfy(r -> {
            assertThat(r.get("code").asString()).isEqualTo("ADMIN");
            assertThat(r.get("restricted").asBoolean()).isTrue();
        }).anySatisfy(r -> {
            assertThat(r.get("code").asString()).isEqualTo("NURSE");
            assertThat(r.get("restricted").asBoolean()).isFalse();
        });
    }

    @Test
    void aRoleChangeNeedsAReasonAndKeepsItOutOfTheAuditLog() throws Exception {
        String manager = covering(MANAGER, "NURSE");
        long id = add("NURSE");

        assertThat(changeRoles(id, manager, " ab ", "CASHIER").body()).contains("validation.TooShort");
        assertThat(changeRoles(id, manager, "Moved desk", "NURSE").body()).contains("validation.Unchanged");
        HttpResponse<String> changed = changeRoles(id, manager, "Moved to the cash desk", "CASHIER");

        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        assertThat(json.readTree(changed.body()).get("roles").get(0).get("code").asString()).isEqualTo("CASHIER");
        assertThat(jdbc.queryForObject("SELECT reason FROM core.user_role_change WHERE user_id = ?", String.class, id))
            .isEqualTo("Moved to the cash desk");
        assertThat(auditDetails(id, "USER_ROLES_CHANGED")).singleElement().asString()
            .contains(String.valueOf(roleId("NURSE")), String.valueOf(roleId("CASHIER")))
            .doesNotContain("cash desk");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM core.user_role_change WHERE user_id = ?", id))
            .hasMessageContaining("cannot be changed or deleted");
    }

    @Test
    void disablingKeepsTheUserWithTheReasonAndEnablingAsksForANewPassword() throws Exception {
        String manager = covering(MANAGER, "NURSE");
        long id = add("NURSE");
        givePassword(id);

        assertThat(disable(id, manager, "BORED").body()).contains("validation.UnknownCode");
        assertThat(disable(id, manager, "SUSPECTED_MISUSE").statusCode()).isEqualTo(200);
        assertThat(listed(id).get("status").asString()).isEqualTo("DISABLED");
        assertThat(listed(id).get("disabledReason").asString()).isEqualTo("SUSPECTED_MISUSE");
        assertThat(disable(id, manager, "LONG_LEAVE").statusCode()).isEqualTo(409);
        assertThat(changeRoles(id, manager, "While away", "CASHIER").statusCode()).isEqualTo(409);

        HttpResponse<String> enabled = send("POST", USERS + "/" + id + "/enable", manager, null);

        assertThat(enabled.statusCode()).as(enabled.body()).isEqualTo(200);
        assertThat(json.readTree(enabled.body()).get("link").get("token").asString()).isNotBlank();
        assertThat(listed(id).get("status").asString()).isEqualTo("INVITED");
        assertThat(send("POST", USERS + "/" + id + "/enable", manager, null).statusCode()).isEqualTo(409);
        assertThat(auditDetails(id, "USER_DISABLED")).singleElement().asString().contains("SUSPECTED_MISUSE");
        assertThat(auditDetails(id, "USER_ENABLED")).hasSize(1);
    }

    @Test
    void anAdminCannotDisableThemselves() throws Exception {
        long id = add("ADMIN");
        givePassword(id);

        HttpResponse<String> response = send("POST", USERS + "/" + id + "/disable", String.valueOf(id), ADMIN,
            "{\"reason\":\"LONG_LEAVE\"}");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("validation.CannotDisableSelf");
    }

    @Test
    void theLastUsableAdminCannotBeDisabledOrDemoted() throws Exception {
        List<Long> others = jdbc.queryForList("SELECT u.id FROM core.app_user u JOIN core.user_role ur ON "
            + "ur.user_id = u.id WHERE ur.role_id = ? AND u.status = 'ACTIVE'", Long.class, roleId("ADMIN"));
        others.forEach(id -> jdbc.update("UPDATE core.app_user SET status = 'LOCKED' WHERE id = ?", id));
        try {
            long last = add("ADMIN");
            givePassword(last);
            add("ADMIN"); // invited, has never signed in: does not count

            assertThat(disable(last, ADMIN, "LONG_LEAVE").body()).contains("validation.LastAdmin");
            assertThat(changeRoles(last, ADMIN, "Stepping down", "NURSE").body()).contains("validation.LastAdmin");

            givePassword(add("ADMIN"));
            assertThat(changeRoles(last, ADMIN, "Stepping down", "NURSE").statusCode()).isEqualTo(200);
        } finally {
            others.forEach(id -> jdbc.update("UPDATE core.app_user SET status = 'ACTIVE' WHERE id = ?", id));
        }
    }

    @Test
    void withoutRoleManageNoOneCanMakeOrTouchSomeoneWhoManagesRoles() throws Exception {
        long admin = add("ADMIN");
        long nurse = add("NURSE");
        String email = email();

        assertThat(send("POST", USERS, MANAGER, newUser("Sneaky Admin", email, roleId("ADMIN"))).statusCode())
            .isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.app_user WHERE email = ?", Integer.class, email))
            .isZero();
        assertThat(changeRoles(nurse, MANAGER, "Promotion", "ADMIN").statusCode()).isEqualTo(403);
        assertThat(changeRoles(admin, MANAGER, "Demotion", "NURSE").statusCode()).isEqualTo(403);
        assertThat(disable(admin, MANAGER, "LONG_LEAVE").statusCode()).isEqualTo(403);
        disable(admin, ADMIN, "LONG_LEAVE");
        assertThat(send("POST", USERS + "/" + admin + "/enable", MANAGER, null).statusCode()).isEqualTo(403);
    }

    /** A link for {@code userId}, made by {@code maker}; true while it can still be used. */
    private String linkFor(long userId, long maker) throws Exception {
        HttpResponse<String> response = send("POST", USERS + "/" + userId + "/password-reset", String.valueOf(maker),
            ADMIN, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return json.readTree(response.body()).get("token").asString();
    }

    private int openLinks(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM core.password_reset WHERE user_id = ? AND used_at IS NULL "
            + "AND cancelled_at IS NULL", Integer.class, userId);
    }

    @Test
    void aRoleChangeCancelsLinksForTheUserAndLinksTheyMade() throws Exception {
        long changed = add("ADMIN");
        long other = add("CASHIER");
        givePassword(add("ADMIN"));
        linkFor(changed, NOT_STORED);
        linkFor(other, changed);

        assertThat(changeRoles(changed, ADMIN, "Back to the ward", "NURSE").statusCode()).isEqualTo(200);

        assertThat(openLinks(changed)).isZero();
        assertThat(openLinks(other)).isZero();
    }

    @Test
    void disablingCancelsTheLinksThatUserMade() throws Exception {
        long leaver = add("ADMIN");
        long other = add("ADMIN");
        linkFor(other, leaver);
        givePassword(add("ADMIN"));   // disabling an admin needs another one who can sign in

        assertThat(disable(leaver, ADMIN, "SUSPECTED_MISUSE").statusCode()).isEqualTo(200);

        assertThat(openLinks(other)).isZero();
    }

    @Test
    void aLinkIsRefusedWhenItsMakerHasSinceLostTheAccess() throws Exception {
        long noLongerAllowed = add("NURSE");
        long target = add("CASHIER");

        // The request still carries the permission it was let in with.
        HttpResponse<String> response = send("POST", USERS + "/" + target + "/password-reset",
            String.valueOf(noLongerAllowed), ADMIN, null);

        assertThat(response.statusCode()).isEqualTo(403);
    }

    @Test
    void aLinkToARoleManagerAlsoNeedsTheMakerToStillManageUsers() throws Exception {
        long maker = add("NURSE");
        long target = add("ADMIN");
        Long rolesOnly = jdbc.queryForObject("INSERT INTO core.role (code, name) VALUES (?, ?) RETURNING id",
            Long.class, "CUSTOM_ROLES_ONLY", "Roles only " + UUID.randomUUID());
        jdbc.update("INSERT INTO core.role_permission (role_id, permission_id) SELECT ?, id FROM core.permission "
            + "WHERE key = 'role.manage'", rolesOnly);
        jdbc.update("INSERT INTO core.user_role (user_id, role_id) VALUES (?, ?)", maker, rolesOnly);
        try {
            assertThat(send("POST", USERS + "/" + target + "/password-reset", String.valueOf(maker), ADMIN, null)
                .statusCode()).isEqualTo(403);
        } finally {
            jdbc.update("DELETE FROM core.role WHERE id = ?", rolesOnly);
        }
    }

    @Test
    void givingRolesIsRefusedWhenTheAssignPermissionWasSinceTakenAway() throws Exception {
        long maker = add("NURSE");
        Long usersOnly = jdbc.queryForObject("INSERT INTO core.role (code, name) VALUES (?, ?) RETURNING id",
            Long.class, "CUSTOM_USERS_ONLY", "Users only " + UUID.randomUUID());
        jdbc.update("INSERT INTO core.role_permission (role_id, permission_id) SELECT ?, id FROM core.permission "
            + "WHERE key = 'user.manage'", usersOnly);
        jdbc.update("INSERT INTO core.user_role (user_id, role_id) VALUES (?, ?)", maker, usersOnly);
        try {
            assertThat(send("POST", USERS, String.valueOf(maker), ADMIN,
                newUser("Nimal Perera", email(), roleId("NURSE"))).statusCode()).isEqualTo(403);
        } finally {
            jdbc.update("DELETE FROM core.role WHERE id = ?", usersOnly);
        }
    }

    @Test
    void makingALinkWaitsForAUserChangeInProgress() throws Exception {
        long target = add("CASHIER");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<HttpResponse<String>> call = transactions.execute(status -> {
                jdbc.query("SELECT pg_advisory_xact_lock(1370001)", rs -> { });
                Future<HttpResponse<String>> running = pool.submit(
                    () -> send("POST", USERS + "/" + target + "/password-reset", ADMIN, null));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted "
                        + "AND objid = 1370001", Integer.class) < 1) {
                    assertThat(running.isDone() || System.nanoTime() > deadline).as("the call waits").isFalse();
                    Thread.onSpinWait();
                }
                return running;
            });
            assertThat(call.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void givingRolesNeedsTheAssignPermission() throws Exception {
        long nurse = add("NURSE");

        assertThat(send("POST", USERS, "user.manage:F", newUser("Nimal Perera", email(), roleId("NURSE")))
            .statusCode()).isEqualTo(403);
        assertThat(changeRoles(nurse, "user.manage:F", "Moved desk", "CASHIER").statusCode()).isEqualTo(403);
        assertThat(disable(nurse, covering("user.manage:F", "NURSE"), "LONG_LEAVE").statusCode()).isEqualTo(200);
    }

    @Test
    void onlyARoleManagerChangesTheirOwnRoles() throws Exception {
        long self = add("NURSE");

        HttpResponse<String> response = send("PUT", USERS + "/" + self + "/roles", String.valueOf(self), MANAGER,
            "{\"roleIds\":[" + roleId("DOCTOR") + "],\"reason\":\"For myself\"}");

        assertThat(response.statusCode()).isEqualTo(403);
    }

    @Test
    void twoDisablesAtOnceLeaveOneAdmin() throws Exception {
        // Callers without an account, so only the last-admin count, made after the lock, can refuse the second.
        assertThat(disableBothAdminsAtOnce((first, second) -> "admin-1")).containsExactlyInAnyOrder(200, 400);
    }

    @Test
    void twoAdminsDisablingEachOtherLeaveOne() throws Exception {
        // The one that waits is disabled by the time it has its turn, so it is refused (AHMS-287).
        assertThat(disableBothAdminsAtOnce((first, second) -> String.valueOf(first)))
            .containsExactlyInAnyOrder(200, 403);
    }

    /**
     * Makes two admins the only usable ones and sends both disables so that they wait for the same lock. The function
     * names who disables its second argument; its first argument is the other admin.
     */
    private List<Integer> disableBothAdminsAtOnce(BiFunction<Long, Long, String> caller) throws Exception {
        List<Long> others = jdbc.queryForList("SELECT u.id FROM core.app_user u JOIN core.user_role ur ON "
            + "ur.user_id = u.id WHERE ur.role_id = ? AND u.status = 'ACTIVE'", Long.class, roleId("ADMIN"));
        others.forEach(id -> jdbc.update("UPDATE core.app_user SET status = 'LOCKED' WHERE id = ?", id));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            long first = add("ADMIN");
            long second = add("ADMIN");
            givePassword(first);
            givePassword(second);
            String disablesSecond = caller.apply(first, second);
            String disablesFirst = caller.apply(second, first);
            List<Future<HttpResponse<String>>> calls = transactions.execute(status -> {
                // Both calls must wait for the same lock before either counts the admins.
                jdbc.query("SELECT pg_advisory_xact_lock(1370001)", rs -> { });
                List<Future<HttpResponse<String>>> started = List.of(
                    pool.submit(() -> send("POST", USERS + "/" + second + "/disable", disablesSecond, ADMIN,
                        "{\"reason\":\"LONG_LEAVE\"}")),
                    pool.submit(() -> send("POST", USERS + "/" + first + "/disable", disablesFirst, ADMIN,
                        "{\"reason\":\"LONG_LEAVE\"}")));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted "
                        + "AND objid = 1370001", Integer.class) < 2) {
                    assertThat(System.nanoTime()).as("both calls wait for the lock").isLessThan(deadline);
                    Thread.onSpinWait();
                }
                return started;
            });
            List<Integer> codes = List.of(calls.get(0).get(10, TimeUnit.SECONDS).statusCode(),
                calls.get(1).get(10, TimeUnit.SECONDS).statusCode());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM core.app_user WHERE id IN (?, ?) "
                + "AND status = 'ACTIVE'", Integer.class, first, second)).isOne();
            return codes;
        } finally {
            pool.shutdownNow();
            others.forEach(id -> jdbc.update("UPDATE core.app_user SET status = 'ACTIVE' WHERE id = ?", id));
        }
    }

    @Test
    void everyCallNeedsUserManage() throws Exception {
        // Valid bodies: an invalid one is refused before the permission is looked at.
        for (String[] call : new String[][] {{"GET", USERS, null}, {"GET", USERS + "/summary", null},
            {"GET", USERS + "/roles", null}, {"POST", USERS, newUser("Nimal Perera", email(), 1)},
            {"PUT", USERS + "/1/roles", "{\"roleIds\":[1],\"reason\":\"Moved\"}"},
            {"POST", USERS + "/1/disable", "{\"reason\":\"LONG_LEAVE\"}"}, {"POST", USERS + "/1/enable", null}}) {
            String what = call[0] + " " + call[1];
            assertThat(send(call[0], call[1], null, call[2]).statusCode()).as(what).isEqualTo(401);
            assertThat(send(call[0], call[1], "role.manage:F", call[2]).statusCode()).as(what).isEqualTo(403);
        }
        assertThat(send("POST", USERS + "/999999999/enable", MANAGER, null).statusCode()).isEqualTo(404);
    }
}
