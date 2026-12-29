package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import com.zettab.ahms.sync.DeviceService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-100: a walk-in entered offline, uploaded later (change type {@code opd.walk-in}). */
class WalkInSyncIT extends PostgresIntegrationTest {

    private static final String GRANT = "appointment.manage:F,patient.create:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    private final List<Long> doctors = new ArrayList<>();
    private String user;
    private String device;
    private String credential;
    private long doctor;
    private long patient;
    private long seq;

    @BeforeEach
    void setUp() {
        user = String.valueOf(OpdFixtures.user(jdbc));
        device = "W" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credential = devices.register(device, "Reception", false, "walkin-it").credential();
        doctor = doctor(true);
        patient = OpdFixtures.patient(jdbc, "NON_PAYING", "ACTIVE");
        seq = 0;
    }

    @AfterEach
    void removeTokens() {
        doctors.forEach(id -> jdbc.update("DELETE FROM opd.queue_token WHERE doctor_id = ?", id));
    }

    private long doctor(boolean active) {
        long id = OpdFixtures.doctor(jdbc, active);
        doctors.add(id);
        return id;
    }

    private String pid(long id) {
        return jdbc.queryForObject("SELECT pid FROM patient.patient WHERE id = ?", String.class, id);
    }

    private String token(int n) {
        return "W-" + device + "-" + String.format("%03d", n);
    }

    private Map<String, Object> walkIn(String pid, String tokenNo) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("pid", pid);
        payload.put("doctorId", doctor);
        payload.put("tokenNo", tokenNo);
        return payload;
    }

    private Map<String, Object> change(String type, Object payload, Instant eventAt) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("seq", ++seq);
        change.put("idempotencyKey", UUID.randomUUID().toString());
        change.put("type", type);
        change.put("eventAt", eventAt.toString());
        change.put("enteredAt", eventAt.toString());
        change.put("enteredBy", user);
        change.put("payload", payload);
        return change;
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    @SafeVarargs
    private List<JsonNode> upload(String grants, Map<String, Object>... changes) throws Exception {
        String body = JSON.writeValueAsString(Map.of("deviceId", device, "changes", List.of(changes)));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/sync/upload"))
            .header("Content-Type", "application/json").header("X-Device-Credential", credential)
            .header("X-Test-User", user).header("X-Test-Grants", grants)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        List<JsonNode> results = new ArrayList<>();
        JSON.readTree(response.body()).get("results").forEach(results::add);
        return results;
    }

    private static String outcome(JsonNode result) {
        JsonNode code = result.get("code");
        return result.get("status").asString() + (code == null || code.isNull() ? "" : " " + code.asString());
    }

    private Map<String, Object> visitOf(long patientId) {
        return jdbc.queryForMap("SELECT v.visit_date, v.visit_type, v.complaint, t.token_no, t.token_date, "
            + "t.arrived_at FROM opd.visit v JOIN opd.queue_token t ON t.visit_id = v.id WHERE v.patient_id = ?",
            patientId);
    }

    private long visits(long patientId) {
        return jdbc.queryForObject("SELECT count(*) FROM opd.visit WHERE patient_id = ?", Long.class, patientId);
    }

    @Test
    void aWalkInKeepsItsDeviceTokenAndTheTimeItHappened() throws Exception {
        Instant arrived = now().minus(1, ChronoUnit.DAYS);
        Map<String, Object> payload = walkIn(pid(patient), token(1));
        payload.put("complaint", "  Knee pain  ");
        Map<String, Object> change = change("opd.walk-in", payload, arrived);

        assertThat(outcome(upload(GRANT, change).getFirst())).isEqualTo("APPLIED");
        assertThat(upload(GRANT, change).getFirst().get("replayed").asBoolean()).isTrue();

        LocalDate day = arrived.atZone(NumberSequenceService.HOSPITAL_ZONE).toLocalDate();
        Map<String, Object> visit = visitOf(patient);
        assertThat(visit.get("visit_date").toString()).isEqualTo(day.toString());
        assertThat(visit.get("token_date").toString()).isEqualTo(day.toString());
        assertThat(visit.get("token_no")).isEqualTo(token(1));
        assertThat(((Timestamp) visit.get("arrived_at")).toInstant()).isEqualTo(arrived);
        assertThat(visit.get("complaint")).isEqualTo("Knee pain");
        assertThat(visit.get("visit_type")).isEqualTo("NON_PAYING");
    }

    @Test
    void aPatientRegisteredOfflineInTheSameBatchReachesTheQueue() throws Exception {
        String temp = "TMP-" + device + "-0001";
        Map<String, Object> registration = new LinkedHashMap<>();
        registration.put("firstName", "Offline Walk");
        registration.put("sexCode", "MALE");
        registration.put("ageYears", 30);
        registration.put("mobile", "0700000001");
        registration.put("language", "EN");
        registration.put("patientType", "NON_PAYING");
        registration.put("privacyNotice", Map.of("signed", true, "signedBy", "PATIENT"));

        List<JsonNode> results = upload(GRANT,
            change("patient.register", Map.of("tempNumber", temp, "quick", true, "registration", registration), now()),
            change("opd.walk-in", walkIn(temp, token(1)), now()));

        assertThat(results).extracting(WalkInSyncIT::outcome).containsExactly("APPLIED", "APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM opd.queue_token t JOIN opd.visit v ON v.id = t.visit_id "
            + "JOIN patient.patient p ON p.id = v.patient_id WHERE p.pid = ? AND t.token_no = ? AND t.doctor_id = ?",
            Long.class, results.getFirst().get("entityId").asString(), token(1), doctor)).isEqualTo(1);
    }

    @Test
    void aRefusalIsFinalAndTheChangesBehindItStillApply() throws Exception {
        long other = OpdFixtures.patient(jdbc, "NON_PAYING", "ACTIVE");
        List<JsonNode> results = upload(GRANT,
            change("opd.walk-in", walkIn(pid(patient), token(1)), now()),
            change("opd.walk-in", walkIn(pid(patient), token(2)), now()),
            change("opd.walk-in", walkIn("NO-SUCH-PID", token(3)), now()),
            change("opd.walk-in", walkIn(pid(other), token(1)), now()),
            change("opd.walk-in", walkIn(pid(other), token(4)), now()));

        assertThat(results).extracting(WalkInSyncIT::outcome).containsExactly("APPLIED",
            "REJECTED OPEN_VISIT_EXISTS", "REJECTED UNKNOWN_PATIENT", "REJECTED TOKEN_ALREADY_USED", "APPLIED");
        assertThat(visits(patient)).isEqualTo(1);
        assertThat(visits(other)).isEqualTo(1);
    }

    @Test
    void aBadTokenDoctorOrTypeIsRefusedAndNothingIsCreated() throws Exception {
        Map<String, Object> online = walkIn(pid(patient), "W-001");
        Map<String, Object> otherDevice = walkIn(pid(patient), "W-REC9-001");
        Map<String, Object> inactive = walkIn(pid(patient), token(1));
        inactive.put("doctorId", doctor(false));
        Map<String, Object> noDoctor = walkIn(pid(patient), token(1));
        noDoctor.remove("doctorId");
        Map<String, Object> noReason = walkIn(pid(patient), token(1));
        noReason.put("visitType", "PAYING");
        Map<String, Object> badType = walkIn(pid(patient), token(1));
        badType.put("visitType", "FREE");
        Map<String, Object> longComplaint = walkIn(pid(patient), token(1));
        longComplaint.put("complaint", "x".repeat(501));

        List<JsonNode> results = upload(GRANT, change("opd.walk-in", online, now()),
            change("opd.walk-in", otherDevice, now()), change("opd.walk-in", inactive, now()),
            change("opd.walk-in", noDoctor, now()), change("opd.walk-in", noReason, now()),
            change("opd.walk-in", badType, now()), change("opd.walk-in", longComplaint, now()));

        assertThat(results).extracting(WalkInSyncIT::outcome).containsOnly("REJECTED VALIDATION_FAILED");
        assertThat(visits(patient)).isZero();
    }

    @Test
    void aNulCharacterAnywhereIsRefusedAndNeverBlocksTheQueue() throws Exception {
        Map<String, Object> complaint = walkIn(pid(patient), token(1));
        complaint.put("complaint", "a\u0000b");
        Map<String, Object> extra = walkIn("\u0000", token(1));
        extra.put("unused", List.of("\u0000"));

        List<JsonNode> results = upload(GRANT, change("opd.walk-in", complaint, now()),
            change("opd.walk-in", extra, now()), change("opd.walk-in", walkIn(pid(patient), token(1)), now()));

        assertThat(results).extracting(WalkInSyncIT::outcome)
            .containsExactly("REJECTED VALIDATION_FAILED", "REJECTED VALIDATION_FAILED", "APPLIED");
    }

    @Test
    void uploadingAWalkInNeedsAppointmentManage() throws Exception {
        JsonNode result = upload("patient.create:F", change("opd.walk-in", walkIn(pid(patient), token(1)), now()))
            .getFirst();

        assertThat(outcome(result)).isEqualTo("REJECTED FORBIDDEN");
        assertThat(visits(patient)).isZero();
    }
}
