package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Import(TempNumberTestHandlers.class)
class TempNumbersIT extends PostgresIntegrationTest {

    private static final String WRITER = TempNumberTestHandlers.PERMISSION + ":F";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    String device;

    @BeforeEach
    void freshDevice() {
        device = newDevice();
        TempNumberTestHandlers.VISITS.clear();
        TempNumberTestHandlers.CHECKED.clear();
        TempNumberTestHandlers.CHECK_FAILS.set(false);
    }

    private final Map<String, String> credentials = new java.util.HashMap<>();

    private String newDevice() {
        String name = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credentials.put(name, devices.register(name, "Reception", false, "temp-it").credential());
        return name;
    }

    private static String change(long seq, String type, String payload) {
        return "{\"seq\":" + seq + ",\"idempotencyKey\":\"" + UUID.randomUUID() + "\",\"type\":\"" + type
            + "\",\"eventAt\":\"2026-12-18T08:00:00Z\",\"enteredAt\":\"2026-12-18T08:05:00Z\",\"payload\":"
            + payload + ",\"enteredBy\":\"u-temp\"}";
    }

    private static String register(long seq, String temp, String permanent) {
        return change(seq, "test.register", "{\"temp\":\"" + temp + "\",\"permanent\":\"" + permanent + "\"}");
    }

    private static String visit(long seq, String id, String patient) {
        return change(seq, "test.visit", "{\"id\":\"" + id + "\",\"patient\":\"" + patient + "\"}");
    }

    private HttpResponse<String> send(String method, String path, String body, String user, String grants)
            throws Exception {
        return send(method, path, body, user, grants, null);
    }

    private HttpResponse<String> send(String method, String path, String body, String user, String grants,
            String credential) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        if (credential != null) {
            request.header("X-Device-Credential", credential);
        }
        if (user != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode upload(String deviceId, String... changes) throws Exception {
        String body = "{\"deviceId\":\"" + deviceId + "\",\"changes\":[" + String.join(",", changes) + "]}";
        HttpResponse<String> response = send("POST", "/api/v1/sync/upload", body, "u-temp", WRITER,
            credentials.get(deviceId));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static String status(JsonNode response, int index) {
        return response.get("results").get(index).get("status").asString();
    }

    @Test
    void anOfflinePatientAndAnOfflineVisitBothMapToThePermanentNumber() throws Exception {
        JsonNode response = upload(device, register(1, "TMP-REC1-0001", "PID000123"),
            visit(2, "v1", "TMP-REC1-0001"), visit(3, "v2", "PID000999"));

        assertThat(status(response, 0)).isEqualTo("APPLIED");
        assertThat(status(response, 1)).isEqualTo("APPLIED");
        assertThat(TempNumberTestHandlers.VISITS).hasSize(2);
        assertThat(TempNumberTestHandlers.VISITS.get(0).get("patient").asString()).isEqualTo("PID000123");
        assertThat(TempNumberTestHandlers.VISITS.get(1).get("patient").asString()).isEqualTo("PID000999");
        assertThat(jdbc.queryForObject("SELECT permanent_number FROM sync.temp_number_map "
            + "WHERE device_id = ? AND temp_number = 'TMP-REC1-0001'", String.class, device))
            .isEqualTo("PID000123");
    }

    @Test
    void theMappingWorksInALaterUploadToo() throws Exception {
        upload(device, register(1, "TMP-REC1-0002", "PID000124"));

        upload(device, visit(2, "v1", "TMP-REC1-0002"));

        assertThat(TempNumberTestHandlers.VISITS.get(0).get("patient").asString()).isEqualTo("PID000124");
    }

    @Test
    void aSecondComputerWithTheSameTemporaryNumberIsNotRewritten() throws Exception {
        String other = newDevice();
        upload(device, register(1, "TMP-REC1-0003", "PID000125"));

        upload(other, visit(1, "v1", "TMP-REC1-0003"));

        assertThat(TempNumberTestHandlers.VISITS.get(0).get("patient").asString()).isEqualTo("TMP-REC1-0003");
    }

    @Test
    void aRegistrationTheModuleRefusesLeavesNoMapping() throws Exception {
        JsonNode response = upload(device,
            change(1, "test.register", "{\"temp\":\"TMP-REC1-0004\",\"permanent\":\"PID000126\",\"reject\":true}"));

        assertThat(status(response, 0)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync.temp_number_map WHERE device_id = ?",
            Integer.class, device)).isZero();
    }

    @Test
    void reusingATemporaryNumberForAnotherPermanentNumberIsRejected() throws Exception {
        upload(device, register(1, "TMP-REC1-0005", "PID000127"));

        JsonNode response = upload(device, register(2, "TMP-REC1-0005", "PID000128"));

        assertThat(status(response, 0)).isEqualTo("REJECTED");
        assertThat(response.get("results").get(0).get("code").asString()).isEqualTo("TEMP_NUMBER_REUSED");
        assertThat(jdbc.queryForObject("SELECT permanent_number FROM sync.temp_number_map "
            + "WHERE device_id = ? AND temp_number = 'TMP-REC1-0005'", String.class, device)).isEqualTo("PID000127");
    }

    @Test
    void aRegistrationSentAgainWithTheSameNumbersChangesNothing() throws Exception {
        upload(device, register(1, "TMP-REC1-0008", "PID000131"));

        JsonNode response = upload(device, register(2, "TMP-REC1-0008", "PID000131"));

        assertThat(status(response, 0)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync.temp_number_map WHERE device_id = ?",
            Integer.class, device)).isEqualTo(1);
    }

    @Test
    void mappingAnAlreadyMappedNumberToTheSameOneChangesNothing(@Autowired TempNumbers tempNumbers) {
        tempNumbers.map(device, "PATIENT", "TMP-REC1-0006", "PID000129", "u", null);
        tempNumbers.map(device, "PATIENT", "TMP-REC1-0006", "PID000129", "u", null);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync.temp_number_map WHERE device_id = ?",
            Integer.class, device)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'TEMP_NUMBER_MAPPED' "
            + "AND details->>'tempNumber' = 'TMP-REC1-0006' AND device_id = ?", Integer.class, device)).isEqualTo(1);
    }

    @Test
    void theMappingIsAuditedWithReferencesOnly() throws Exception {
        upload(device, register(1, "TMP-REC1-0007", "PID000130"));

        String details = jdbc.queryForObject("SELECT details::text FROM audit.audit_event "
            + "WHERE action = 'TEMP_NUMBER_MAPPED' AND device_id = ?", String.class, device);
        assertThat(details).contains("TMP-REC1-0007").contains("PID000130").contains("PATIENT");
    }

    @Test
    void thePostUploadCheckRunsOncePerAppliedChangeAndNotOnARepeat() throws Exception {
        String reg = register(1, "TMP-REC1-0008", "PID000131");
        String refused = change(2, "test.register",
            "{\"temp\":\"TMP-REC1-0009\",\"permanent\":\"PID000132\",\"reject\":true}");

        upload(device, reg, refused);
        upload(device, reg);

        assertThat(TempNumberTestHandlers.CHECKED).containsExactly(
            new PostUploadCheck.AppliedChange(device, "test.register", "PID000131", "u-temp"));
    }

    @Test
    void aCheckThatThrowsNeitherFailsTheUploadNorStopsTheNextChange() throws Exception {
        TempNumberTestHandlers.CHECK_FAILS.set(true);

        JsonNode response = upload(device, register(1, "TMP-REC1-0010", "PID000133"),
            visit(2, "v1", "TMP-REC1-0010"));

        assertThat(status(response, 0)).isEqualTo("APPLIED");
        assertThat(status(response, 1)).isEqualTo("APPLIED");
        assertThat(TempNumberTestHandlers.CHECKED).hasSize(2);
        assertThat(TempNumberTestHandlers.VISITS.get(0).get("patient").asString()).isEqualTo("PID000133");
    }

    @Test
    void thePendingListShowsAMappingUntilItsDocumentsAreReissued() throws Exception {
        upload(device, register(1, "TMP-REC1-0011", "PID000134"));
        String path = "/api/v1/sync/temp-numbers?permanentNumber=PID000134";

        JsonNode pending = JSON.readTree(send("GET", path, null, "u-view", "patient.view:F").body());
        assertThat(pending).hasSize(1);
        assertThat(pending.get(0).get("tempNumber").asString()).isEqualTo("TMP-REC1-0011");
        assertThat(pending.get(0).get("deviceId").asString()).isEqualTo(device);
        long id = pending.get(0).get("id").asLong();

        assertThat(send("POST", "/api/v1/sync/temp-numbers/" + id + "/reissued", null, "u-reg", "patient.create:F")
            .statusCode()).isEqualTo(204);

        assertThat(JSON.readTree(send("GET", path, null, "u-view", "patient.view:F").body())).isEmpty();
        List<String> audited = jdbc.queryForList("SELECT user_id FROM audit.audit_event "
            + "WHERE action = 'TEMP_NUMBER_REISSUED' AND entity_id = ?", String.class, Long.toString(id));
        assertThat(audited).containsExactly("u-reg");
        assertThat(send("POST", "/api/v1/sync/temp-numbers/" + id + "/reissued", null, "u-reg", "patient.create:F")
            .statusCode()).isEqualTo(409);
        assertThat(send("POST", "/api/v1/sync/temp-numbers/999999999/reissued", null, "u-reg", "patient.create:F")
            .statusCode()).isEqualTo(404);
    }

    @Test
    void aLimitedPatientViewCannotLookUpTemporaryNumbers() throws Exception {
        assertThat(send("GET", "/api/v1/sync/temp-numbers?permanentNumber=PID000134", null, "u-adm", "patient.view:L")
            .statusCode()).isEqualTo(403);
    }

    @Test
    void thePermissionsAreChecked() throws Exception {
        String path = "/api/v1/sync/temp-numbers?permanentNumber=PID000134";

        assertThat(send("GET", path, null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", path, null, "u-x", "patient.create:F").statusCode()).isEqualTo(403);
        assertThat(send("POST", "/api/v1/sync/temp-numbers/1/reissued", null, "u-x", "patient.view:F").statusCode())
            .isEqualTo(403);
    }

    /** AHMS-116: a number made by another computer, and the way back from the permanent number. */
    @Test
    void aMappingIsFoundByItsTemporaryAndByItsPermanentNumber(@Autowired TempNumbers tempNumbers) {
        String other = newDevice();
        String temp = "TMP-" + device + "-0001";
        String permanent = "PID" + device;
        tempNumbers.map(device, "PATIENT", temp, permanent, "u-temp", null);

        assertThat(tempNumbers.permanentOf(other, "PATIENT", temp)).contains(permanent);
        assertThat(tempNumbers.permanentOf(other, "RX", temp)).isEmpty();
        assertThat(tempNumbers.temporaryOf("PATIENT", List.of(permanent, "NONE")))
            .isEqualTo(Map.of(permanent, temp));
        assertThat(tempNumbers.temporaryOf("PATIENT", List.of())).isEmpty();

        tempNumbers.map(other, "PATIENT", temp, permanent + "X", "u-temp", null);
        assertThat(tempNumbers.permanentOf(device, "PATIENT", temp)).contains(permanent);
        assertThat(tempNumbers.permanentOf(newDevice(), "PATIENT", temp)).isEmpty();
    }
}
