package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** AHMS-89: who may use the queue, and what the endpoints send. */
class QueueControllerIT extends PostgresIntegrationTest {

    private static final String BASE = "/api/v1/opd/queue";
    private static final String GRANT = "appointment.manage:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    QueueService queue;

    private long doctor;
    private long patient;

    @BeforeEach
    void setUp() {
        doctor = OpdFixtures.doctor(jdbc, true);
        patient = OpdFixtures.patient(jdbc, "NON_PAYING", "ACTIVE");
    }

    @AfterEach
    void removeTokens() {
        jdbc.update("DELETE FROM opd.queue_token WHERE doctor_id = ?", doctor);
    }

    private HttpResponse<String> call(String method, String path, String grants, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + BASE + path))
            .header("Content-Type", "application/json")
            .method(method, json == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json));
        if (grants != null) {
            request.header("X-Test-User", "it-" + UUID.randomUUID()).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private QueueTicket walkIn() {
        return queue.walkIn(patient, doctor, null, null, "it");
    }

    @Test
    void notSignedInIs401() throws Exception {
        assertThat(call("GET", "", null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/display", null, null).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/doctors/" + doctor + "/call-next", null, "{}").statusCode()).isEqualTo(401);
    }

    @Test
    void everyEndpointNeedsAppointmentManage() throws Exception {
        String other = "patient.view:F";
        assertThat(call("GET", "", other, null).statusCode()).isEqualTo(403);
        assertThat(call("GET", "/display", other, null).statusCode()).isEqualTo(403);
        assertThat(call("GET", "/tokens/1", other, null).statusCode()).isEqualTo(403);
        assertThat(call("POST", "/doctors/" + doctor + "/call-next", other, "{}").statusCode()).isEqualTo(403);
        assertThat(call("POST", "/appointments/1/check-in", other, null).statusCode()).isEqualTo(403);
    }

    @Test
    void theBoardShowsNamesAndTheDisplayDoesNot() throws Exception {
        String token = walkIn().tokenNo();

        assertThat(call("GET", "", GRANT, null).body()).contains(token).contains("Visit Test");
        assertThat(call("GET", "/display", GRANT, null).body()).contains(token)
            .doesNotContain("Visit Test").doesNotContain("patient");
    }

    @Test
    void callNextMovesTheQueueOnAndRefusesAStaleRequest() throws Exception {
        String token = walkIn().tokenNo();
        String path = "/doctors/" + doctor + "/call-next";

        HttpResponse<String> called = call("POST", path, GRANT, "{\"currentTokenId\":null}");

        assertThat(called.statusCode()).isEqualTo(200);
        assertThat(called.body()).contains("\"current\":{").contains(token);
        assertThat(call("POST", path, GRANT, "{\"currentTokenId\":null}").statusCode()).isEqualTo(409);
        assertThat(call("POST", "/doctors/999999999/call-next", GRANT, "{}").statusCode()).isEqualTo(404);
    }

    @Test
    void checkingInABookingReturnsTheTicket() throws Exception {
        long appointment = jdbc.queryForObject("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, "
            + "created_by) VALUES (?, ?, ?, 'it') RETURNING id", Long.class, patient, doctor,
            Timestamp.from(Instant.now()));
        String path = "/appointments/" + appointment + "/check-in";

        HttpResponse<String> response = call("POST", path, GRANT, null);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.body()).contains("\"tokenNo\":\"A-").doesNotContain("Visit Test");
        assertThat(call("POST", path, GRANT, null).statusCode()).isEqualTo(409);
    }
}
