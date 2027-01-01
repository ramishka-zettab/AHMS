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

/** AHMS-291: a role can hold a permission as limited only when something narrows it; otherwise it acts as full. */
class LimitedGrantIT extends PostgresIntegrationTest {

    private static final String ROLES = "/api/v1/admin/roles";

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

    /** Otherwise saving a seeded role unchanged would be refused. */
    @Test
    void everyLimitedGrantOfTheDefaultRolesStaysAllowed() {
        assertThat(LimitedGrants.KEYS).containsAll(jdbc.queryForList("SELECT DISTINCT p.key FROM core.role_permission rp "
            + "JOIN core.permission p ON p.id = rp.permission_id JOIN core.role r ON r.id = rp.role_id "
            + "WHERE rp.limited AND r.code NOT LIKE 'CUSTOM\\_%' AND r.can_see IS NOT NULL", String.class));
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
