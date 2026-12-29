package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AHMS-93: doctor profiles, kept by whoever manages users. */
class DoctorProfileIT extends PostgresIntegrationTest {

    private static final String GRANT = "user.manage:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();

    private HttpResponse<String> call(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/opd/doctor-profiles" + path))
            .header("Content-Type", "application/json")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        if (grants != null) {
            request.header("X-Test-User", "it-" + UUID.randomUUID()).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String body(long userId, String extra) {
        return "{\"userId\":" + userId + ",\"registrationNumber\":\" IT-1 \",\"title\":\"Physician\","
            + "\"room\":\"3\",\"genderCode\":\"FEMALE\",\"active\":true" + extra + "}";
    }

    private JsonNode find(JsonNode list, String field, long value) {
        for (JsonNode node : list) {
            if (node.get(field).asLong() == value) {
                return node;
            }
        }
        return null;
    }

    private JsonNode users() throws Exception {
        return json.readTree(call("GET", "/users", GRANT, null).body());
    }

    @Test
    void notSignedInIs401AndAnotherKeyIs403() throws Exception {
        long user = OpdFixtures.user(jdbc);
        for (String[] request : new String[][] {{"GET", ""}, {"GET", "/users"}, {"POST", ""}, {"PUT", "/1"}}) {
            String body = request[0].equals("GET") ? null : body(user, "");
            assertThat(call(request[0], request[1], null, body).statusCode()).isEqualTo(401);
            assertThat(call(request[0], request[1], "appointment.manage:F", body).statusCode()).isEqualTo(403);
        }
    }

    @Test
    void aProfileIsCreatedListedAndChangedAndAuditedWithIdsOnly() throws Exception {
        long user = OpdFixtures.user(jdbc);
        assertThat(find(users(), "id", user)).isNotNull();

        HttpResponse<String> created = call("POST", "", GRANT, body(user, ""));
        assertThat(created.statusCode()).isEqualTo(201);
        long id = json.readTree(created.body()).get("id").asLong();
        JsonNode listed = find(json.readTree(call("GET", "", GRANT, null).body()), "id", id);
        assertThat(listed.get("name").asString()).isEqualTo("Test");
        assertThat(listed.get("registrationNumber").asString()).isEqualTo("IT-1");
        assertThat(listed.get("genderCode").asString()).isEqualTo("FEMALE");
        assertThat(find(users(), "id", user)).isNull();

        HttpResponse<String> changed = call("PUT", "/" + id, GRANT,
            "{\"registrationNumber\":\"IT-2\",\"title\":\" \",\"active\":false,\"version\":0}");
        assertThat(call("PUT", "/" + id, GRANT,
            "{\"registrationNumber\":\"IT-3\",\"active\":true,\"version\":0}").statusCode()).isEqualTo(409);
        assertThat(changed.statusCode()).isEqualTo(200);
        JsonNode view = json.readTree(changed.body());
        assertThat(view.get("userId").asLong()).isEqualTo(user);
        assertThat(view.get("registrationNumber").asString()).isEqualTo("IT-2");
        assertThat(view.get("title").isNull()).isTrue();
        assertThat(view.get("room").isNull()).isTrue();
        assertThat(view.get("active").asBoolean()).isFalse();

        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'doctor_profile' "
                + "AND entity_id = ? ORDER BY id", String.class, String.valueOf(id)))
            .containsExactly("DOCTOR_PROFILE_CREATED", "DOCTOR_PROFILE_UPDATED");
        assertThat(jdbc.queryForList("SELECT details::text FROM audit.audit_event WHERE entity = 'doctor_profile' "
                + "AND entity_id = ?", String.class, String.valueOf(id)))
            .noneMatch(details -> details.contains("IT-") || details.contains("Physician"));
    }

    @Test
    void badInputIsRefusedAndOneUserHasOneProfile() throws Exception {
        long user = OpdFixtures.user(jdbc);
        assertThat(call("POST", "", GRANT, "{}").statusCode()).isEqualTo(400);
        assertThat(call("POST", "", GRANT, "{\"registrationNumber\":\"IT\",\"active\":true}").statusCode())
            .isEqualTo(400);
        assertThat(call("POST", "", GRANT, body(Long.MAX_VALUE, "")).statusCode()).isEqualTo(400);
        for (String bad : new String[] {"\"registrationNumber\":\"  \"",
            "\"registrationNumber\":\"" + "x".repeat(51) + "\"", "\"title\":\"" + "x".repeat(101) + "\"",
            "\"room\":\"a\\u0000b\"", "\"genderCode\":\"NOPE\""}) {
            // A repeated field takes the last value.
            assertThat(call("POST", "", GRANT, body(user, "," + bad)).statusCode()).as(bad).isEqualTo(400);
        }
        long disabled = OpdFixtures.user(jdbc);
        jdbc.update("UPDATE core.app_user SET status = 'DISABLED' WHERE id = ?", disabled);
        assertThat(find(users(), "id", disabled)).isNull();
        assertThat(call("POST", "", GRANT, body(disabled, "")).statusCode()).isEqualTo(400);

        assertThat(call("POST", "", GRANT, body(user, "")).statusCode()).isEqualTo(201);
        assertThat(call("POST", "", GRANT, body(user, "")).statusCode()).isEqualTo(409);
        assertThat(call("PUT", "/" + Long.MAX_VALUE, GRANT, body(user, "")).statusCode()).isEqualTo(404);
    }
}
