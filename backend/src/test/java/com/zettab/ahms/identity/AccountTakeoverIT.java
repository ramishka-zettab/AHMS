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
 * AHMS-289: without {@code role.manage} nobody gets a way into an account that holds more than they do, and nobody
 * raises their own store access.
 */
class AccountTakeoverIT extends PostgresIntegrationTest {

    private static final String USERS = "/api/v1/admin/users";
    private static final String SCOPES = "/api/v1/admin/store-scope/";
    private static final String MANAGER = "user.manage:F,user.scope.assign:F";
    private static final String ROLE_MANAGER = MANAGER + ",role.manage:F";
    private static final String DOMAIN = "@ahms289.test";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @AfterEach
    void takeTestRolesAway() {
        String users = "(SELECT id FROM core.app_user WHERE email LIKE '%" + DOMAIN + "')";
        jdbc.update("DELETE FROM core.user_role WHERE user_id IN " + users);
        jdbc.update("DELETE FROM core.user_store_scope WHERE user_id IN " + users);
        // Other tests expect only the default roles.
        jdbc.update("DELETE FROM core.role WHERE code LIKE 'TAKEOVER\\_%' OR code LIKE 'CUSTOM\\_%'");
    }

    private long user(String... roles) {
        String email = "u-" + UUID.randomUUID() + DOMAIN;
        long id = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name, email) "
            + "VALUES (?, 'Takeover Test', ?) RETURNING id", Long.class, email, email);
        for (String role : roles) {
            jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role WHERE code = ?",
                id, role);
        }
        return id;
    }

    /** A role of its own holding just these permissions; returns its code. */
    private String roleWith(String... keys) {
        String code = "TAKEOVER_" + UUID.randomUUID().toString().replace("-", "").toUpperCase();
        jdbc.update("INSERT INTO core.role (code, name) VALUES (?, ?)", code, code);
        for (String key : keys) {
            jdbc.update("INSERT INTO core.role_permission (role_id, permission_id, limited) "
                + "SELECT r.id, p.id, false FROM core.role r, core.permission p WHERE r.code = ? AND p.key = ?",
                code, key);
        }
        return code;
    }

    private void storeLevel(long userId, String location, String level) {
        jdbc.update("INSERT INTO core.user_store_scope (user_id, location_code, level) VALUES (?, ?, ?)", userId,
            location, level);
    }

    private int send(String method, String path, String actor, String grants, String stores, String body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json")
            .header("X-Test-User", actor)
            .header("X-Test-Grants", grants);
        if (stores != null) {
            request.header("X-Test-Stores", stores);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private int link(long target, String actor, String grants) throws Exception {
        return send("POST", USERS + "/" + target + "/password-reset", actor, grants, null, null);
    }

    private int disable(long target, String actor, String grants) throws Exception {
        return send("POST", USERS + "/" + target + "/disable", actor, grants, null, "{\"reason\":\"LONG_LEAVE\"}");
    }

    private int openLinks(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM core.password_reset WHERE user_id = ? AND used_at IS NULL "
            + "AND cancelled_at IS NULL", Integer.class, userId);
    }

    @Test
    void noLinkDisableOrEnableForAnAccountWithPermissionsTheCallerLacks() throws Exception {
        long doctor = user("DOCTOR");

        assertThat(link(doctor, "admin-1", MANAGER)).isEqualTo(403);
        assertThat(disable(doctor, "admin-1", MANAGER)).isEqualTo(403);
        jdbc.update("UPDATE core.app_user SET status = 'DISABLED', disabled_reason = 'LONG_LEAVE' WHERE id = ?",
            doctor);
        assertThat(send("POST", USERS + "/" + doctor + "/enable", "admin-1", MANAGER, null, null)).isEqualTo(403);
        assertThat(openLinks(doctor)).isZero();
    }

    @Test
    void aCallerWhoHoldsEverythingTheAccountHoldsMayResetIt() throws Exception {
        long manager = user();
        long therapist = user("THERAPIST");
        // The therapist's grants are limited or full; the caller holds each in full.
        assertThat(link(therapist, "admin-1",
            MANAGER + ",patient.view:F,consultation.view:F,therapy.session.record:F,treatment.plan.manage:F")).isEqualTo(201);
        assertThat(link(manager, "admin-1", MANAGER)).isEqualTo(201);
    }

    @Test
    void aLimitedGrantDoesNotCoverAFullOne() throws Exception {
        long therapist = user("THERAPIST");

        assertThat(link(therapist, "admin-1",
            MANAGER + ",patient.view:L,consultation.view:L,therapy.session.record:L,treatment.plan.manage:L")).isEqualTo(403);
    }

    @Test
    void aStoreLevelAboveTheCallersOwnIsRefused() throws Exception {
        long keeper = user();
        storeLevel(keeper, "S1", "FULL");
        String path = USERS + "/" + keeper + "/password-reset";

        assertThat(send("POST", path, "admin-1", MANAGER, "S1:VIEW", null)).isEqualTo(403);
        assertThat(send("POST", path, "admin-1", MANAGER, "S1:FULL", null)).isEqualTo(201);
    }

    @Test
    void whoeverManagesRolesNeedsNoCover() throws Exception {
        long doctor = user("DOCTOR");
        long keeper = user("STORE1_KEEPER");

        assertThat(link(doctor, "admin-1", ROLE_MANAGER)).isEqualTo(201);
        assertThat(link(keeper, "admin-1", ROLE_MANAGER)).isEqualTo(201);
        assertThat(disable(doctor, "admin-1", ROLE_MANAGER)).isEqualTo(200);
    }

    /** Otherwise the account could be emptied, given a link and then given its roles back. */
    @Test
    void theRolesOfAnAccountWithMoreAccessCannotBeTakenAway() throws Exception {
        long doctor = user("DOCTOR");
        long reception = jdbc.queryForObject("SELECT id FROM core.role WHERE code = 'RECEPTION'", Long.class);

        assertThat(send("PUT", USERS + "/" + doctor + "/roles", "admin-1", MANAGER, null,
            "{\"roleIds\":[" + reception + "],\"reason\":\"Moved desk\"}")).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT r.code FROM core.user_role ur JOIN core.role r ON r.id = ur.role_id "
            + "WHERE ur.user_id = ?", String.class, doctor)).isEqualTo("DOCTOR");
    }

    /** Otherwise the level could be removed, a link made and used, and the level put back. */
    @Test
    void theStoreAccessOfAnAccountWithMoreAccessCannotBeTakenAway() throws Exception {
        long keeper = user();
        storeLevel(keeper, "S1", "FULL");

        assertThat(send("PATCH", SCOPES + keeper, "admin-1", MANAGER, "S1:VIEW", "{\"stores\":{\"S1\":\"NONE\"}}"))
            .isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT level FROM core.user_store_scope WHERE user_id = ?", String.class,
            keeper)).isEqualTo("FULL");
    }

    /** The request's grants were read before it waited for its turn; the account may hold less by then. */
    @Test
    void whatTheCallerNoLongerHoldsDoesNotCoverAnything() throws Exception {
        long caller = user(roleWith("user.manage"));
        long therapist = user("THERAPIST");

        assertThat(link(therapist, String.valueOf(caller),
            MANAGER + ",patient.view:F,consultation.view:F,therapy.session.record:F")).isEqualTo(403);
    }

    @Test
    void nobodyWithoutRoleManageRaisesTheirOwnStoreLevel() throws Exception {
        // The account must really hold user.scope.assign, or it is refused for that instead.
        long self = user(roleWith("user.scope.assign"));
        storeLevel(self, "S1", "VIEW");
        String me = String.valueOf(self);

        assertThat(send("PATCH", SCOPES + self, me, MANAGER, "S1:VIEW", "{\"stores\":{\"S1\":\"FULL\"}}"))
            .isEqualTo(403);
        assertThat(send("PATCH", SCOPES + self, me, MANAGER, "S1:VIEW", "{\"stores\":{\"S2\":\"VIEW\"}}"))
            .isEqualTo(403);
        assertThat(send("PATCH", SCOPES + self, me, MANAGER, "S1:VIEW", "{\"stores\":{\"S1\":\"NONE\"}}"))
            .isEqualTo(200);
    }

    /** A level set on the account stays after the role that gave it is taken away. */
    @Test
    void aLevelHeldThroughARoleCannotBeMadeOnesOwn() throws Exception {
        long self = user(roleWith("user.scope.assign"), "STORE1_KEEPER");

        assertThat(send("PATCH", SCOPES + self, String.valueOf(self), MANAGER, "S1:FULL",
            "{\"stores\":{\"S1\":\"FULL\"}}")).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.user_store_scope WHERE user_id = ?", Integer.class,
            self)).isZero();
    }

    @Test
    void aRoleManagerMayRaiseTheirOwnStoreLevel() throws Exception {
        long self = user("ADMIN");

        assertThat(send("PATCH", SCOPES + self, String.valueOf(self), ROLE_MANAGER, null,
            "{\"stores\":{\"S1\":\"FULL\"}}")).isEqualTo(200);
    }

    /** A link is checked only when it is made, so more access for the account ends it. */
    @Test
    void raisingAStoreLevelCancelsTheAccountsOpenLinks() throws Exception {
        long target = user();
        assertThat(link(target, "admin-1", MANAGER)).isEqualTo(201);

        assertThat(send("PATCH", SCOPES + target, "admin-1", MANAGER, null, "{\"stores\":{\"S1\":\"FULL\"}}"))
            .isEqualTo(200);

        assertThat(openLinks(target)).isZero();
    }

    /** Inviting a new person is assigning access, which user.scope.assign already allows. */
    @Test
    void aNewUserCanStillBeInvitedWithAnyRoleThatMayBeGiven() throws Exception {
        long doctor = jdbc.queryForObject("SELECT id FROM core.role WHERE code = 'DOCTOR'", Long.class);
        String email = "u-" + UUID.randomUUID() + DOMAIN;

        assertThat(send("POST", USERS, "admin-1", MANAGER, null,
            "{\"name\":\"New Doctor\",\"email\":\"" + email + "\",\"roleIds\":[" + doctor + "]}"))
            .isEqualTo(201);
    }

    @Test
    void wideningARoleCancelsTheOpenLinksOfItsHolders() throws Exception {
        String name = "Takeover " + UUID.randomUUID();
        String roles = "/api/v1/admin/roles";
        assertThat(send("POST", roles, "admin-1", ROLE_MANAGER, null,
            "{\"name\":\"" + name + "\",\"grants\":{\"patient.view\":\"LIMITED\"},\"stores\":{},\"lockVersion\":0}"))
            .isEqualTo(201);
        long role = jdbc.queryForObject("SELECT id FROM core.role WHERE name = ?", Long.class, name);
        long target = user();
        jdbc.update("INSERT INTO core.user_role (user_id, role_id) VALUES (?, ?)", target, role);
        assertThat(link(target, "admin-1", MANAGER + ",patient.view:F")).isEqualTo(201);

        assertThat(send("PUT", roles + "/" + role, "admin-1", ROLE_MANAGER, null,
            "{\"name\":\"" + name + "\",\"grants\":{\"patient.view\":\"FULL\"},\"stores\":{},\"lockVersion\":0}"))
            .isEqualTo(200);

        assertThat(openLinks(target)).isZero();
    }

    @Test
    void addingStoreAccessToARoleCancelsTheOpenLinksOfItsHolders() throws Exception {
        long target = user(roleWith("patient.view"));
        long role = jdbc.queryForObject("SELECT role_id FROM core.user_role WHERE user_id = ?", Long.class, target);
        String name = "Takeover " + UUID.randomUUID();
        assertThat(link(target, "admin-1", MANAGER + ",patient.view:F")).isEqualTo(201);

        assertThat(send("PUT", "/api/v1/admin/roles/" + role, "admin-1", ROLE_MANAGER, null, "{\"name\":\"" + name
            + "\",\"grants\":{\"patient.view\":\"FULL\"},\"stores\":{\"S1\":\"FULL\"},\"lockVersion\":0}"))
            .isEqualTo(200);

        assertThat(openLinks(target)).isZero();
    }
}
