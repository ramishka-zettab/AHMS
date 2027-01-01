package com.zettab.ahms.ipd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Calls and synthetic wards shared by the tests of ward setup (AHMS-74) and the bed board (AHMS-79). */
abstract class BedItSupport extends PostgresIntegrationTest {

    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private String user;
    /** The wards the signed-in user is assigned to. */
    String wards = "";

    String user() {
        if (user == null) {
            user = String.valueOf(jdbc.queryForObject("INSERT INTO core.app_user (username, display_name, status) "
                + "VALUES (?, 'Ward Tester', 'ACTIVE') RETURNING id", Long.class, "w-" + UUID.randomUUID()));
        }
        return user;
    }

    HttpResponse<String> send(String method, String path, String grants, Object body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body.toString()))
            .header("Content-Type", "application/json");
        if (grants != null) {
            request.header("X-Test-User", user()).header("X-Test-Grants", grants).header("X-Test-Wards", wards);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** "field code" of each field error of a 400. */
    static List<String> refusals(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        List<String> found = new ArrayList<>();
        for (JsonNode issue : JSON.readTree(response.body()).get("fieldErrors")) {
            found.add(issue.get("field").asString() + " " + issue.get("messageKey").asString().replace("validation.", ""));
        }
        return found;
    }

    /** A change by someone who sees the bed as it is now. */
    ObjectNode stateBody(long bed, String from, String to, String reason) {
        return JSON.createObjectNode().put("from", from).put("to", to).put("reason", reason).put("seen", mark(bed));
    }

    /** The mark of the bed's state; any mark for a bed that does not exist. */
    String mark(long bed) {
        return jdbc.queryForList("SELECT state_mark::text FROM ipd.bed WHERE id = ?", String.class, bed).stream()
            .findFirst().orElseGet(() -> UUID.randomUUID().toString());
    }

    String state(long bed) {
        return jdbc.queryForObject("SELECT state FROM ipd.bed WHERE id = ?", String.class, bed);
    }

    String wardOf(long bed) {
        return jdbc.queryForObject("SELECT w.code FROM ipd.bed b JOIN ipd.room r ON r.id = b.room_id "
            + "JOIN ipd.ward w ON w.id = r.ward_id WHERE b.id = ?", String.class, bed);
    }

    int audited(String action, String entity, long id) {
        return jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = ? AND entity = ? "
            + "AND entity_id = ?", Integer.class, action, entity, String.valueOf(id));
    }
}
