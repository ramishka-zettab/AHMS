package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AHMS-100: doctors on duty, walk-in check-in and today's visits. */
class WalkInControllerIT extends PostgresIntegrationTest {

    private static final String GRANT = "appointment.manage:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();
    private long doctor;
    private long patient;

    @BeforeEach
    void setUp() {
        doctor = OpdFixtures.doctor(jdbc, true);
        session(doctor);
        patient = OpdFixtures.patient(jdbc, "NON_PAYING", "ACTIVE");
    }

    @AfterEach
    void removeRows() {
        jdbc.update("DELETE FROM opd.queue_token WHERE doctor_id = ?", doctor);
        jdbc.update("DELETE FROM opd.leave WHERE doctor_id = ?", doctor);
    }

    private void session(long doctorId) {
        jdbc.update("INSERT INTO opd.schedule (doctor_id, weekday, start_time, end_time) "
            + "VALUES (?, ?, TIME '08:00', TIME '12:00')", doctorId, today().getDayOfWeek().getValue());
    }

    private static LocalDate today() {
        return LocalDate.now(NumberSequenceService.HOSPITAL_ZONE);
    }

    private HttpResponse<String> call(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/opd" + path))
            .header("Content-Type", "application/json")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        if (grants != null) {
            request.header("X-Test-User", "it-" + UUID.randomUUID()).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String walkInBody(long patientId, String extra) {
        return "{\"patientId\":" + patientId + ",\"doctorId\":" + doctor + extra + "}";
    }

    private JsonNode find(JsonNode list, String field, long value) {
        for (JsonNode node : list) {
            if (node.get(field).asLong() == value) {
                return node;
            }
        }
        throw new AssertionError("no " + field + " " + value);
    }

    private JsonNode doctorCard() throws Exception {
        return find(json.readTree(call("GET", "/doctors", GRANT, null).body()), "doctorId", doctor);
    }

    @Test
    void notSignedInIs401AndAnotherKeyIs403() throws Exception {
        String body = walkInBody(patient, "");
        assertThat(call("GET", "/doctors", null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/visits/today", null, null).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/walk-ins", null, body).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/doctors", "patient.view:F", null).statusCode()).isEqualTo(403);
        assertThat(call("GET", "/visits/today", "patient.view:F", null).statusCode()).isEqualTo(403);
        assertThat(call("POST", "/walk-ins", "patient.view:F", body).statusCode()).isEqualTo(403);
    }

    @Test
    void aWalkInGetsATokenAndTheNextOneWaitsBehindIt() throws Exception {
        assertThat(doctorCard().get("onDuty").asBoolean()).isTrue();
        assertThat(doctorCard().get("waiting").asInt()).isZero();

        HttpResponse<String> first = call("POST", "/walk-ins", GRANT,
            walkInBody(patient, ",\"complaint\":\"  Knee pain  \""));
        assertThat(first.statusCode()).isEqualTo(201);
        JsonNode result = json.readTree(first.body());
        assertThat(result.get("ticket").get("tokenNo").asString()).startsWith("W");
        assertThat(result.get("ahead").asInt()).isZero();
        assertThat(result.get("estimatedWaitMinutes").asInt()).isZero();
        assertThat(jdbc.queryForObject("SELECT complaint FROM opd.visit WHERE patient_id = ?", String.class, patient))
            .isEqualTo("Knee pain");

        JsonNode second = json.readTree(call("POST", "/walk-ins", GRANT,
            walkInBody(OpdFixtures.patient(jdbc, "PAYING", "ACTIVE"), ",\"complaint\":\" \"")).body());
        assertThat(second.get("ahead").asInt()).isEqualTo(1);
        // limits.token_slot is seeded as 10 minutes.
        assertThat(second.get("estimatedWaitMinutes").asInt()).isEqualTo(10);
        assertThat(doctorCard().get("waiting").asInt()).isEqualTo(2);
    }

    @Test
    void aDoctorOnLeaveOrWithoutASessionTodayIsNotOnDutyAndTakesNoWalkIn() throws Exception {
        jdbc.update("INSERT INTO opd.leave (doctor_id, from_date, to_date, reason) VALUES (?, ?, ?, 'it')",
            doctor, today(), today());
        assertThat(doctorCard().get("onDuty").asBoolean()).isFalse();
        assertThat(call("POST", "/walk-ins", GRANT, walkInBody(patient, "")).statusCode()).isEqualTo(400);

        long noSession = OpdFixtures.doctor(jdbc, true);
        JsonNode cards = json.readTree(call("GET", "/doctors", GRANT, null).body());
        assertThat(find(cards, "doctorId", noSession).get("onDuty").asBoolean()).isFalse();
    }

    @Test
    void badInputAndASecondOpenVisitAreRefused() throws Exception {
        assertThat(call("POST", "/walk-ins", GRANT, "{}").statusCode()).isEqualTo(400);
        assertThat(call("POST", "/walk-ins", GRANT,
            walkInBody(patient, ",\"complaint\":\"" + "x".repeat(501) + "\"")).statusCode()).isEqualTo(400);
        // PostgreSQL cannot store a NUL character.
        assertThat(call("POST", "/walk-ins", GRANT,
                walkInBody(patient, ",\"complaint\":\"a\\u0000b\"")).statusCode())
            .isEqualTo(400);
        assertThat(call("POST", "/walk-ins", GRANT,
                walkInBody(patient, ",\"visitType\":\"PAYING\",\"reason\":\"a\\u0000b\""))
            .statusCode()).isEqualTo(400);
        // A type other than the patient's default needs a reason.
        assertThat(call("POST", "/walk-ins", GRANT, walkInBody(patient, ",\"visitType\":\"PAYING\"")).statusCode())
            .isEqualTo(400);
        assertThat(call("POST", "/walk-ins", GRANT, walkInBody(patient, "")).statusCode()).isEqualTo(201);
        assertThat(call("POST", "/walk-ins", GRANT, walkInBody(patient, "")).statusCode()).isEqualTo(409);
    }

    @Test
    void todaysVisitsShowArrivalStatusAndBillingState() throws Exception {
        JsonNode before = json.readTree(call("GET", "/visits/today", GRANT, null).body()).get("summary");
        long paying = OpdFixtures.patient(jdbc, "PAYING", "ACTIVE");
        call("POST", "/walk-ins", GRANT, walkInBody(patient, ""));
        call("POST", "/walk-ins", GRANT, walkInBody(paying, ""));
        jdbc.update("UPDATE opd.visit SET status = 'COMPLETED', completed_at = now(), consultation_amount = 0 "
            + "WHERE patient_id = ?", paying);

        JsonNode today = json.readTree(call("GET", "/visits/today", GRANT, null).body());
        JsonNode summary = today.get("summary");
        assertThat(summary.get("visits").asInt()).isEqualTo(before.get("visits").asInt() + 2);
        assertThat(summary.get("paying").asInt()).isEqualTo(before.get("paying").asInt() + 1);
        assertThat(summary.get("nonPaying").asInt()).isEqualTo(before.get("nonPaying").asInt() + 1);
        assertThat(summary.get("notBilled").asInt()).isEqualTo(before.get("notBilled").asInt() + 1);

        JsonNode waiting = find(today.get("visits"), "patientId", patient);
        assertThat(waiting.get("status").asString()).isEqualTo("WAITING");
        assertThat(waiting.get("billing").asString()).isEqualTo("NO_CHARGE");
        assertThat(waiting.get("tokenNo").asString()).startsWith("W");
        assertThat(waiting.get("doctorName").asString()).isEqualTo("Test");
        assertThat(waiting.get("patientName").asString()).isEqualTo("Visit Test");
        JsonNode done = find(today.get("visits"), "patientId", paying);
        assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(done.get("billing").asString()).isEqualTo("TO_BILL");
    }
}
