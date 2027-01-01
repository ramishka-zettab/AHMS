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
import tools.jackson.databind.ObjectMapper;

/** AHMS-291: a role can hold a permission as limited only when something narrows it; otherwise it acts as full. */
class LimitedGrantIT extends PostgresIntegrationTest {

    private static final String ROLES = "/api/v1/admin/roles";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    /** Other tests expect only the default roles. */
    @AfterEach
    void removeCreatedRoles() {
        jdbc.update("DELETE FROM core.role WHERE code LIKE 'CUSTOM\\_%'");
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json")
            .header("X-Test-User", "admin-1")
            .header("X-Test-Grants", "role.manage:F")
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> create(String key, String access) throws Exception {
        return send("POST", ROLES, "{\"name\":\"Limited " + UUID.randomUUID() + "\",\"grants\":{\"" + key
            + "\":\"" + access + "\"},\"stores\":{},\"lockVersion\":0}");
    }

    @Test
    void aPermissionWithNoNarrowingRuleCannotBeLimited() throws Exception {
        for (String key : new String[] {"appointment.manage", "patient.create", "inventory.receive", "user.manage",
            "settings.edit"}) {
            HttpResponse<String> refused = create(key, "LIMITED");
            assertThat(refused.statusCode()).as(key).isEqualTo(400);
            assertThat(refused.body()).as(key).contains("validation.LimitedNotAllowed");
            assertThat(create(key, "FULL").statusCode()).as(key).isEqualTo(201);
        }
        assertThat(create("patient.view", "LIMITED").statusCode()).isEqualTo(201);
    }

    /** A default role holds these as limited, but nothing narrows them yet. */
    @Test
    void aDefaultRolesGrantThatNothingNarrowsCannotBeChosenAnew() throws Exception {
        for (String key : new String[] {"store1.view", "transfer.receive", "sync.status.view", "report.financial"}) {
            assertThat(create(key, "LIMITED").body()).as(key).contains("validation.LimitedNotAllowed");
        }
        assertThat(create("inventory.adjust", "LIMITED").statusCode()).isEqualTo(201);
    }

    @Test
    void aRoleKeepsALimitedGrantItAlreadyHasButGainsNone() throws Exception {
        long id = JSON.readTree(create("audit.view", "FULL").body()).get("id").asLong();
        jdbc.update("INSERT INTO core.role_permission (role_id, permission_id, limited) "
            + "SELECT ?, id, true FROM core.permission WHERE key = 'store1.view'", id);
        String name = jdbc.queryForObject("SELECT name FROM core.role WHERE id = ?", String.class, id);
        String body = "{\"name\":\"" + name + "\",\"grants\":{\"store1.view\":\"LIMITED\",\"audit.view\":\"%s\"},"
            + "\"stores\":{},\"lockVersion\":%d}";

        assertThat(send("PUT", ROLES + "/" + id, body.formatted("FULL", 0)).statusCode()).isEqualTo(200);
        assertThat(send("PUT", ROLES + "/" + id, body.formatted("LIMITED", 1)).body())
            .contains("validation.LimitedNotAllowed");
    }

    /** Bed availability only, and the package list without selling (AHMS-53, AHMS-79). */
    @Test
    void theBedBoardAndPackageKeysCanBeLimited() throws Exception {
        for (String key : new String[] {"bed.allocate", "package.sell"}) {
            assertThat(create(key, "LIMITED").statusCode()).as(key).isEqualTo(201);
        }
    }

    @Test
    void everyKeyThatMayBeLimitedIsInTheCatalogue() {
        assertThat(jdbc.queryForList("SELECT key FROM core.permission", String.class))
            .containsAll(LimitedGrants.KEYS);
    }

    @Test
    void theCatalogueSaysWhichPermissionsMayBeLimited() throws Exception {
        String body = send("GET", ROLES + "/permissions", null).body();

        assertThat(body).containsPattern("\\{\"key\":\"patient\\.view\"[^}]*\"limitable\":true")
            .containsPattern("\\{\"key\":\"patient\\.create\"[^}]*\"limitable\":false");
    }
}
