package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-139: a doctor sees and advances their own queue, and nobody else's. */
class MyQueueIT extends PostgresIntegrationTest {

    private static final String BASE = "/api/v1/opd/my-queue";
    private static final String GRANTS = "queue.serve:F,patient.view:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    QueueService queue;

    private long user;
    private long doctor;
    private long otherDoctor;
    private final List<Long> doctors = new ArrayList<>();

    @BeforeEach
    void setUp() {
        user = OpdFixtures.user(jdbc);
        doctor = jdbc.queryForObject("INSERT INTO opd.doctor_profile (user_id, registration_number, room) "
            + "VALUES (?, 'IT-REG', '7') RETURNING id", Long.class, user);
        otherDoctor = OpdFixtures.doctor(jdbc, true);
        doctors.addAll(List.of(doctor, otherDoctor));
    }

    @AfterEach
    void removeTokens() {
        for (long id : doctors) {
            jdbc.update("DELETE FROM opd.queue_token WHERE doctor_id = ?", id);
            jdbc.update("UPDATE opd.appointment SET status = 'NO_SHOW' WHERE doctor_id = ? AND status = 'BOOKED'", id);
        }
        doctors.clear();
    }

    private HttpResponse<String> call(String method, String path, Long as, String grants, String json)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + BASE + path))
            .header("Content-Type", "application/json")
            .method(method, json == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json));
        if (as != null) {
            request.header("X-Test-User", String.valueOf(as)).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode mine() throws Exception {
        HttpResponse<String> response = call("GET", "", user, GRANTS, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> callNext(String current) throws Exception {
        return call("POST", "/call-next", user, GRANTS, "{\"currentTokenId\":" + current + "}");
    }

    private long patient(String type) {
        return OpdFixtures.patient(jdbc, type, "ACTIVE");
    }

    private QueueTicket walkIn(long patient, long doctorId) {
        return queue.walkIn(patient, doctorId, null, null, "it");
    }

    private void book(long patient, long doctorId, String type) {
        jdbc.update("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, visit_type, type_change_reason, "
            + "created_by) VALUES (?, ?, ?, ?, ?, 'it')", patient, doctorId, Timestamp.from(Instant.now()), type,
            type == null ? null : "reason");
    }

    private static List<String> tokens(JsonNode rows) {
        List<String> tokens = new ArrayList<>();
        rows.forEach(row -> tokens.add(row.get("tokenNo").asString()));
        return tokens;
    }

    @Test
    void notSignedInIs401() throws Exception {
        assertThat(call("GET", "", null, null, null).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/call-next", null, null, "{}").statusCode()).isEqualTo(401);
    }

    @Test
    void needsQueueServeAndAFullPatientView() throws Exception {
        walkIn(patient("PAYING"), doctor);
        for (String grants : List.of("appointment.manage:F,patient.view:F", "queue.serve:F",
                "queue.serve:F,patient.view:L")) {
            for (HttpResponse<String> response : List.of(call("GET", "", user, grants, null),
                    call("POST", "/call-next", user, grants, "{}"))) {
                assertThat(response.statusCode()).as(grants).isEqualTo(403);
                assertThat(response.body()).doesNotContain("Visit Test");
            }
        }
    }

    @Test
    void showsOnlyTheSignedInDoctorsQueueAndIgnoresADoctorIdFromTheRequest() throws Exception {
        String own = walkIn(patient("PAYING"), doctor).tokenNo();
        String other = walkIn(patient("PAYING"), otherDoctor).tokenNo();
        book(patient("PAYING"), otherDoctor, null);

        JsonNode queueNow = JSON.readTree(call("GET", "?doctorId=" + otherDoctor, user, GRANTS, null).body());

        assertThat(queueNow.get("doctorId").asLong()).isEqualTo(doctor);
        assertThat(queueNow.get("room").asString()).isEqualTo("7");
        assertThat(tokens(queueNow.get("waiting"))).containsExactly(own).doesNotContain(other);
        assertThat(queueNow.get("toArrive").size()).isZero();

        call("POST", "/call-next?doctorId=" + otherDoctor, user, GRANTS,
            "{\"currentTokenId\":null,\"doctorId\":" + otherDoctor + "}");
        assertThat(jdbc.queryForList("SELECT status FROM opd.queue_token WHERE doctor_id = ?", String.class,
            otherDoctor)).containsExactly("WAITING");
    }

    @Test
    void aUserWithNoDoctorProfileIsToldSoAndCannotCall() throws Exception {
        long nobody = OpdFixtures.user(jdbc);
        walkIn(patient("PAYING"), doctor);

        JsonNode none = JSON.readTree(call("GET", "", nobody, GRANTS, null).body());

        assertThat(none.get("doctorId").isNull()).isTrue();
        assertThat(none.get("waiting").size()).isZero();
        assertThat(call("POST", "/call-next", nobody, GRANTS, "{}").statusCode()).isEqualTo(404);
    }

    @Test
    void rowsCarryThePatientDetailsAndAllergyState() throws Exception {
        long allergic = patient("PAYING");
        jdbc.update("UPDATE patient.patient SET allergy_status = 'RECORDED' WHERE id = ?", allergic);
        jdbc.update("INSERT INTO patient.allergy (patient_id, substance, reaction, recorded_by) "
            + "VALUES (?, 'Yashtimadhu', 'rash', ?)", allergic, user);
        jdbc.update("INSERT INTO patient.allergy (patient_id, substance, state, recorded_by) "
            + "VALUES (?, 'Withdrawn', 'ENTERED_IN_ERROR', ?)", allergic, user);
        long clear = patient("NON_PAYING");
        jdbc.update("UPDATE patient.patient SET allergy_status = 'NONE_KNOWN' WHERE id = ?", clear);
        walkIn(allergic, doctor);
        walkIn(clear, doctor);
        book(patient("NON_PAYING"), doctor, "PAYING");
        book(patient("NON_PAYING"), doctor, null);

        JsonNode now = mine();

        JsonNode first = now.get("waiting").get(0);
        assertThat(first.get("patientName").asString()).isEqualTo("Visit Test");
        assertThat(first.get("pid").asString()).isNotBlank();
        assertThat(first.get("sexCode").asString()).isEqualTo("F");
        assertThat(first.get("age").asInt()).isGreaterThan(30);
        assertThat(first.get("visitType").asString()).isEqualTo("PAYING");
        assertThat(first.get("time").asString()).isNotBlank();
        assertThat(first.get("allergyStatus").asString()).isEqualTo("RECORDED");
        assertThat(first.get("allergies").size()).isEqualTo(1);
        assertThat(first.get("allergies").get(0).get("substance").asString()).isEqualTo("Yashtimadhu");
        assertThat(now.get("waiting").get(1).get("allergyStatus").asString()).isEqualTo("NONE_KNOWN");
        assertThat(now.get("toArrive").size()).isEqualTo(2);
        assertThat(now.get("toArrive").get(0).get("visitType").asString()).isEqualTo("PAYING");
        assertThat(now.get("toArrive").get(1).get("visitType").asString()).isEqualTo("NON_PAYING");
        assertThat(now.get("toArrive").get(1).get("allergyStatus").asString()).isEqualTo("NOT_RECORDED");
        assertThat(now.get("toArrive").get(1).get("tokenNo").isNull()).isTrue();
    }

    @Test
    void callNextMarksSeenCallsTheNextUpdatesTheVisitAndIsAudited() throws Exception {
        String first = walkIn(patient("PAYING"), doctor).tokenNo();
        String second = walkIn(patient("PAYING"), doctor).tokenNo();

        HttpResponse<String> called = callNext("null");

        assertThat(called.statusCode()).as(called.body()).isEqualTo(200);
        JsonNode now = JSON.readTree(called.body());
        assertThat(now.get("current").get("tokenNo").asString()).isEqualTo(first);
        long currentId = now.get("current").get("tokenId").asLong();
        assertThat(jdbc.queryForObject("SELECT v.status FROM opd.visit v JOIN opd.queue_token t ON t.visit_id = v.id "
            + "WHERE t.id = ?", String.class, currentId)).isEqualTo("IN_CONSULTATION");
        assertThat(callNext("null").statusCode()).isEqualTo(409);

        JsonNode after = JSON.readTree(callNext(String.valueOf(currentId)).body());

        assertThat(after.get("current").get("tokenNo").asString()).isEqualTo(second);
        assertThat(tokens(after.get("seen"))).containsExactly(first);
        assertThat(after.get("waiting").size()).isZero();
        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'queue_token' "
            + "AND user_id = ? ORDER BY id", String.class, String.valueOf(user)))
            .containsExactly("QUEUE_CALLED", "QUEUE_SEEN", "QUEUE_CALLED");
    }

    private List<String> views(long patientId) {
        return jdbc.queryForList("SELECT details::text FROM audit.audit_event WHERE action = "
            + "'PATIENT_RECORD_VIEWED' AND entity = 'patient' AND entity_id = ? AND user_id = ?", String.class,
            String.valueOf(patientId), String.valueOf(user));
    }

    @Test
    void eachPatientShownIsAuditedOnceHoweverOftenTheScreenAsks() throws Exception {
        long waiting = patient("PAYING");
        long booked = patient("PAYING");
        walkIn(waiting, doctor);
        book(booked, doctor, null);

        mine();
        mine();
        callNext("null");

        for (long id : List.of(waiting, booked)) {
            assertThat(views(id)).singleElement().asString().contains("my-queue").doesNotContain("Visit Test");
        }
        long later = patient("PAYING");
        walkIn(later, doctor);
        mine();
        assertThat(views(later)).hasSize(1);
        assertThat(views(waiting)).hasSize(1);
    }

    @Test
    void theCountsCarryNoPatientDataAndAreNotAudited() throws Exception {
        long first = patient("PAYING");
        walkIn(first, doctor);
        walkIn(patient("PAYING"), doctor);
        book(patient("PAYING"), doctor, null);
        walkIn(patient("PAYING"), otherDoctor);

        HttpResponse<String> response = call("GET", "/counts", user, GRANTS, null);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()))
            .isEqualTo(JSON.readTree("{\"doctorId\":" + doctor + ",\"total\":3,\"waiting\":2,\"seen\":0}"));
        assertThat(views(first)).isEmpty();
        long nobody = OpdFixtures.user(jdbc);
        assertThat(JSON.readTree(call("GET", "/counts", nobody, GRANTS, null).body()).get("doctorId").isNull())
            .isTrue();
        assertThat(call("GET", "/counts", user, "appointment.manage:F,patient.view:F", null).statusCode())
            .isEqualTo(403);
        assertThat(call("GET", "/counts", null, null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void anotherDoctorsTokenAsTheCurrentOneIsRefusedAndChangesNothing() throws Exception {
        walkIn(patient("PAYING"), doctor);
        walkIn(patient("PAYING"), otherDoctor);
        walkIn(patient("PAYING"), otherDoctor);
        long theirs = queue.callNext(otherDoctor, null, "it").current().tokenId();
        String state = "SELECT concat(id, status) FROM opd.queue_token WHERE doctor_id IN (?, ?) ORDER BY id";
        List<String> before = jdbc.queryForList(state, String.class, doctor, otherDoctor);

        assertThat(callNext(String.valueOf(theirs)).statusCode()).isEqualTo(409);

        assertThat(jdbc.queryForList(state, String.class, doctor, otherDoctor)).isEqualTo(before);
    }

    @Test
    void theDoctorsQueueKeyDoesNotOpenReceptionsQueue() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/opd/queue"))
            .header("X-Test-User", String.valueOf(user)).header("X-Test-Grants", GRANTS).build();

        assertThat(HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
            .isEqualTo(403);
    }
}
