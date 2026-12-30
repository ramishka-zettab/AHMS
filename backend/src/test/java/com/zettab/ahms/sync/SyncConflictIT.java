package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.refdata.NewRefItem;
import com.zettab.ahms.refdata.RefLabels;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-28: a clash keeps both versions, is shown to a person, and money and stock are never auto-merged. */
@Import(ConflictTestHandlers.class)
class SyncConflictIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String RECEPTION = "patient.create:F,patient.view:F";
    private static final String REVIEWER = "conflict.resolve:F,patient.create:F,patient.view:F";
    private static final String STOCK_REVIEWER = "conflict.resolve:L,test.stock.write:F";
    private static final String BASE = "/api/v1/sync/conflicts";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    private static String relationship;

    @Autowired
    ReferenceDataService refData;

    String user;

    @BeforeEach
    void setUp() {
        user = String.valueOf(jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Sync conflict test') RETURNING id",
            Long.class, "conflict-" + UUID.randomUUID()));
        if (relationship == null) {
            relationship = "Z" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
            refData.addItem("relationship",
                new NewRefItem(relationship, new RefLabels("Test item", null, null), null), "it", null);
        }
    }

    // ---- patient record clashes

    @Test
    void anUpdateMadeFromTheCurrentVersionIsApplied() throws Exception {
        Patient p = patient();
        String device = device();

        JsonNode result = upload(device, 1, "patient.update", update(p, 0, "0711111111"), RECEPTION);

        assertThat(result.get("status").asString()).isEqualTo("APPLIED");
        assertThat(mobile(p)).isEqualTo("0711111111");
        assertThat(conflicts(device)).isZero();
    }

    @Test
    void aStaleUpdateKeepsBothVersionsAndOverwritesNothing() throws Exception {
        Patient p = patient();
        String first = device();
        String second = device();
        upload(first, 1, "patient.update", update(p, 0, "0711111111"), RECEPTION);

        JsonNode result = upload(second, 1, "patient.update", update(p, 0, "0722222222"), RECEPTION);

        assertThat(result.get("status").asString()).isEqualTo("REJECTED");
        assertThat(result.get("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(mobile(p)).isEqualTo("0711111111");
        JsonNode detail = detail(idOf(second), REVIEWER);
        assertThat(detail.get("kind").asString()).isEqualTo("RECORD");
        assertThat(detail.get("status").asString()).isEqualTo("OPEN");
        assertThat(detail.get("deviceId").asString()).isEqualTo(second);
        assertThat(detail.get("serverDeviceId").asString()).isEqualTo(first);
        assertThat(detail.get("deviceValues").get("mobile").asString()).isEqualTo("0722222222");
        assertThat(detail.get("serverValues").get("mobile").asString()).isEqualTo("0711111111");
        assertThat(detail.get("label").asString()).contains(p.pid());
    }

    @Test
    void sendingTheClashingChangeAgainMakesNoSecondClash() throws Exception {
        Patient p = patient();
        upload(device(), 1, "patient.update", update(p, 0, "0711111111"), RECEPTION);
        String device = device();
        String key = UUID.randomUUID().toString();

        upload(device, 1, key, "patient.update", update(p, 0, "0722222222"), RECEPTION);
        JsonNode again = upload(device, 1, key, "patient.update", update(p, 0, "0722222222"), RECEPTION);

        assertThat(again.get("replayed").asBoolean()).isTrue();
        assertThat(again.get("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(conflicts(device)).isEqualTo(1);
    }

    @Test
    void aComputersOwnEarlierEditsAreNotAClashWithItsLaterOnes() throws Exception {
        Patient p = patient();
        String device = device();

        upload(device, 1, "patient.update", update(p, 0, "0711111111"), RECEPTION);
        JsonNode second = upload(device, 2, "patient.update", update(p, 0, "0722222222"), RECEPTION);
        JsonNode third = upload(device, 3, "patient.update", update(p, 0, "0733333333"), RECEPTION);

        assertThat(second.get("status").asString()).isEqualTo("APPLIED");
        assertThat(third.get("status").asString()).isEqualTo("APPLIED");
        assertThat(mobile(p)).isEqualTo("0733333333");
        assertThat(conflicts(device)).isZero();
    }

    @Test
    void anotherPersonsChangeBetweenTwoEditsOfOneComputerIsAClash() throws Exception {
        Patient p = patient();
        String device = device();
        upload(device, 1, "patient.update", update(p, 0, "0711111111"), RECEPTION);
        upload(device(), 1, "patient.update", update(p, 1, "0744444444"), RECEPTION);

        JsonNode late = upload(device, 2, "patient.update", update(p, 0, "0722222222"), RECEPTION);

        assertThat(late.get("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(mobile(p)).isEqualTo("0744444444");
    }

    // ---- two people on one computer (AHMS-273)

    @Test
    void anOlderEditArrivingAfterAColleaguesNewerOneIsAClash() throws Exception {
        Patient p = patient();
        String device = device();
        String author = user;
        user = anotherUser();
        uploadAfter(device, 2, 0, update(p, 0, "0722222222"));
        user = author;

        JsonNode late = uploadAfter(device, 1, 0, update(p, 0, "0711111111"));

        assertThat(late.get("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(mobile(p)).isEqualTo("0722222222");
    }

    @Test
    void aColleaguesEditIsNotPartOfTheSameRun() throws Exception {
        Patient p = patient();
        String device = device();
        uploadAfter(device, 1, 0, update(p, 0, "0711111111"));
        user = anotherUser();

        JsonNode unseen = uploadAfter(device, 2, 0, update(p, 0, "0722222222"));
        // Made on top of the first author's version, so it applies; it starts a run of its own.
        JsonNode seen = uploadAfter(device, 3, 2, update(p, 1, "0733333333"));
        JsonNode stillUnseen = uploadAfter(device, 4, 3, update(p, 0, "0744444444"));

        assertThat(unseen.get("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(seen.get("status").asString()).isEqualTo("APPLIED");
        assertThat(stillUnseen.get("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(mobile(p)).isEqualTo("0733333333");
    }

    @Test
    void anAuthorsTwoEditsInARowAreNotAClashWhenTheyNameThePreviousNumber() throws Exception {
        Patient p = patient();
        String device = device();

        uploadAfter(device, 2, 0, update(p, 0, "0711111111"));
        JsonNode second = uploadAfter(device, 5, 2, update(p, 0, "0722222222"));

        assertThat(second.get("status").asString()).isEqualTo("APPLIED");
        assertThat(mobile(p)).isEqualTo("0722222222");
        assertThat(conflicts(device)).isZero();
    }

    @Test
    void aRememberedEditWithNoAuthorOrALaterNumberIsNoRun() throws Exception {
        for (String change : List.of("user_id = NULL, last_seq = NULL", "last_seq = 99")) {
            Patient p = patient();
            String device = device();
            uploadAfter(device, 1, 0, update(p, 0, "0711111111"));
            assertThat(jdbc.update("UPDATE sync.device_edit SET " + change + " WHERE device_id = ?", device))
                .isEqualTo(1);

            JsonNode second = uploadAfter(device, 2, 1, update(p, 0, "0722222222"));

            assertThat(second.get("code").asString()).as(change).isEqualTo("VERSION_CONFLICT");
        }
    }

    @Test
    void anUpdateForNobodyIsRefusedAndDoesNotBlockTheQueue() throws Exception {
        JsonNode result = upload(device(), 1, "patient.update",
            update(new Patient(0, "PID999999999"), 0, "0711111111"), RECEPTION);

        assertThat(result.get("status").asString()).isEqualTo("REJECTED");
    }

    @Test
    void keepDeviceAppliesTheUploadedVersion() throws Exception {
        Clash clash = patientClash();

        HttpResponse<String> response = resolve(clash.id(),
            Map.of("choice", "KEEP_DEVICE", "serverVersion", 1), REVIEWER);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(mobile(clash.patient())).isEqualTo("0722222222");
        assertThat(JSON.readTree(response.body()).get("status").asString()).isEqualTo("RESOLVED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = "
            + "'SYNC_CONFLICT_RESOLVED' AND entity_id = ?", Integer.class, String.valueOf(clash.id()))).isEqualTo(1);
    }

    @Test
    void keepServerChangesNothingAndClosesTheClash() throws Exception {
        Clash clash = patientClash();

        assertThat(resolve(clash.id(), Map.of("choice", "KEEP_SERVER", "serverVersion", 1), REVIEWER).statusCode())
            .isEqualTo(200);

        assertThat(mobile(clash.patient())).isEqualTo("0711111111");
        assertThat(resolve(clash.id(), Map.of("choice", "KEEP_DEVICE", "serverVersion", 1), REVIEWER).statusCode())
            .as("already resolved").isEqualTo(409);
    }

    @Test
    void mergeTakesOnlyTheChosenFieldsFromTheDevice() throws Exception {
        Patient p = patient();
        upload(device(), 1, "patient.update", update(p, 0, "0711111111", "server@example.test"), RECEPTION);
        String device = device();
        upload(device, 1, "patient.update", update(p, 0, "0722222222", "device@example.test"), RECEPTION);

        HttpResponse<String> response = resolve(idOf(device),
            Map.of("choice", "MERGE", "deviceFields", List.of("email"), "serverVersion", 1), REVIEWER);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(mobile(p)).isEqualTo("0711111111");
        assertThat(jdbc.queryForObject("SELECT email FROM patient.patient_contact WHERE patient_id = ?",
            String.class, p.id())).isEqualTo("device@example.test");
    }

    @Test
    void aDecisionMadeOnAnOutOfDateScreenIsRefused() throws Exception {
        Clash clash = patientClash();
        upload(device(), 1, "patient.update", update(clash.patient(), 1, "0755555555"), RECEPTION);

        assertThat(resolve(clash.id(), Map.of("choice", "KEEP_DEVICE", "serverVersion", 1), REVIEWER).statusCode())
            .isEqualTo(409);

        assertThat(mobile(clash.patient())).isEqualTo("0755555555");
        assertThat(detail(clash.id(), REVIEWER).get("status").asString()).isEqualTo("OPEN");
    }

    @Test
    void aRecordClashCannotBeClosedByACorrection() throws Exception {
        Clash clash = patientClash();

        assertThat(resolve(clash.id(), Map.of("choice", "CORRECTED", "correctionRef", "X"), REVIEWER).statusCode())
            .isEqualTo(400);
    }

    @Test
    void aStaleEditIsKeptEvenWhenTheNewerRecordWouldNowRefuseIt() throws Exception {
        Patient p = patient();
        Map<String, Object> withAddress = update(p, 0, "0711111111");
        details(withAddress).put("address", "1 Sample Lane");
        upload(device(), 1, "patient.update", withAddress, RECEPTION);
        String device = device();

        JsonNode result = upload(device, 1, "patient.update", update(p, 0, "0722222222"), RECEPTION);

        assertThat(result.get("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(detail(idOf(device), REVIEWER).get("deviceValues").get("mobile").asString())
            .isEqualTo("0722222222");
    }

    @Test
    void aContactTheComputerDidNotSendIsNeverWrittenBack() throws Exception {
        Patient p = patient();
        upload(device(), 1, "patient.update", withContact(update(p, 0, "0711111111"), "First Contact"), RECEPTION);
        String device = device();
        upload(device, 1, "patient.update", update(p, 0, "0722222222"), RECEPTION);
        upload(device(), 1, "patient.update", withContact(update(p, 1, "0711111111"), "Newer Contact"), RECEPTION);

        assertThat(detail(idOf(device), REVIEWER).get("deviceValues").has("emergencyName")).isFalse();
        HttpResponse<String> response =
            resolve(idOf(device), Map.of("choice", "KEEP_DEVICE", "serverVersion", 2), REVIEWER);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(mobile(p)).isEqualTo("0722222222");
        assertThat(jdbc.queryForObject("SELECT name FROM patient.emergency_contact WHERE patient_id = ?",
            String.class, p.id())).isEqualTo("Newer Contact");
    }

    // ---- stock and money

    @Test
    void twoComputersDispensingTheLastUnitsAreRecordedForAPerson() throws Exception {
        String stock = "BATCH-" + UUID.randomUUID();
        String first = device();
        String second = device();

        JsonNode a = upload(first, 1, "test.dispense", Map.of("id", stock), "test.stock.write:F");
        JsonNode b = upload(second, 1, "test.dispense", Map.of("id", stock), "test.stock.write:F");

        assertThat(a.get("code").asString()).isEqualTo("STOCK_SHORTFALL");
        assertThat(b.get("code").asString()).isEqualTo("STOCK_SHORTFALL");
        assertThat(conflicts(first) + conflicts(second)).isEqualTo(2);
    }

    @Test
    void stockAndMoneyClashesNeedACorrectingTransaction() throws Exception {
        for (String type : List.of("test.dispense", "test.payment")) {
            String device = device();
            upload(device, 1, type, Map.of("id", "X-" + device), "test.stock.write:F");
            long id = idOf(device);

            for (String choice : List.of("KEEP_DEVICE", "KEEP_SERVER", "MERGE")) {
                assertThat(resolve(id, Map.of("choice", choice, "serverVersion", 0), STOCK_REVIEWER).statusCode())
                    .as(type + " " + choice).isEqualTo(400);
            }
            assertThat(resolve(id, Map.of("choice", "CORRECTED"), STOCK_REVIEWER).statusCode()).isEqualTo(400);
            assertThat(resolve(id, Map.of("choice", "CORRECTED", "correctionRef", "NOPE"), STOCK_REVIEWER)
                .statusCode()).isEqualTo(400);
            assertThat(resolve(id, Map.of("choice", "CORRECTED", "correctionRef",
                ConflictTestHandlers.VALID_CORRECTION), STOCK_REVIEWER).statusCode()).isEqualTo(200);
            // The module is told which clash the correction is for, not only which record.
            assertThat(ConflictTestHandlers.VERIFIED).anySatisfy(clash -> {
                assertThat(clash.id()).isEqualTo(id);
                assertThat(clash.createdAt()).isNotNull();
                assertThat(clash.deviceValues()).containsEntry("quantity", "5");
            });
        }
    }

    @Test
    void theDatabaseRefusesToMergeStockOrToDeleteOrRewriteAClash() throws Exception {
        String device = device();
        upload(device, 1, "test.dispense", Map.of("id", "Y-" + device), "test.stock.write:F");
        long id = idOf(device);

        assertThatThrownBy(() -> jdbc.update("UPDATE sync.conflict SET status = 'RESOLVED', resolution = "
            + "'KEEP_DEVICE', resolved_by = 'x', resolved_at = now() WHERE id = ?", id))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE sync.conflict SET device_values = '{}'::jsonb WHERE id = ?", id))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM sync.conflict WHERE id = ?", id))
            .isInstanceOf(DataAccessException.class);
    }

    // ---- who may see and decide

    @Test
    void withoutConflictResolveNothingIsListedShownOrResolved() throws Exception {
        Clash clash = patientClash();

        assertThat(call("GET", BASE, null, RECEPTION).statusCode()).isEqualTo(403);
        assertThat(call("GET", BASE + "/" + clash.id(), null, RECEPTION).statusCode()).isEqualTo(403);
        assertThat(resolve(clash.id(), Map.of("choice", "KEEP_DEVICE", "serverVersion", 1), RECEPTION).statusCode())
            .isEqualTo(403);
        assertThat(mobile(clash.patient())).isEqualTo("0711111111");
    }

    @Test
    void someoneWhoMayNotSeePatientsSeesThatAClashExistsButNoValues() throws Exception {
        Clash clash = patientClash();
        String admin = "conflict.resolve:F,patient.view:L";

        JsonNode detail = detail(clash.id(), admin);

        assertThat(detail.get("valuesHidden").asBoolean()).isTrue();
        assertThat(detail.get("deviceValues").isNull()).isTrue();
        assertThat(detail.get("serverValues").isNull()).isTrue();
        assertThat(detail.get("label").isNull()).isTrue();
        assertThat(resolve(clash.id(), Map.of("choice", "KEEP_SERVER", "serverVersion", 1), admin).statusCode())
            .isEqualTo(403);
    }

    @Test
    void aLimitedReviewerSeesOnlyTheClashesOfTheirOwnArea() throws Exception {
        Clash patientClash = patientClash();
        String device = device();
        upload(device, 1, "test.dispense", Map.of("id", "Z-" + device), "test.stock.write:F");

        JsonNode page = JSON.readTree(call("GET", BASE + "?size=100", null, STOCK_REVIEWER).body());

        assertThat(page.get("items").values()).isNotEmpty()
            .allSatisfy(item -> assertThat(item.get("entity").asString()).startsWith("test_"));
        assertThat(call("GET", BASE + "/" + patientClash.id(), null, STOCK_REVIEWER).statusCode()).isEqualTo(404);
    }

    // ---- helpers

    private record Patient(long id, String pid) { }

    private record Clash(long id, Patient patient) { }

    /** Two computers changed one patient's mobile; the server holds 0711111111, the clash holds 0722222222. */
    private Clash patientClash() throws Exception {
        Patient p = patient();
        upload(device(), 1, "patient.update", update(p, 0, "0711111111"), RECEPTION);
        String device = device();
        upload(device, 1, "patient.update", update(p, 0, "0722222222"), RECEPTION);
        return new Clash(idOf(device), p);
    }

    private Patient patient() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        StringBuilder name = new StringBuilder("Zc");
        ThreadLocalRandom.current().ints(12, 'a', 'z' + 1).forEach(c -> name.append((char) c));
        body.put("firstName", name.toString());
        body.put("sexCode", "MALE");
        body.put("dateOfBirth",
            LocalDate.of(1890, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(40_000)).toString());
        body.put("mobile", "07" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L)));
        body.put("language", "EN");
        body.put("patientType", "PAYING");
        body.put("privacyNotice", Map.of("signed", true, "signedBy", "PATIENT"));
        String device = device();
        JsonNode result = upload(device, 1, "patient.register",
            Map.of("tempNumber", "TMP-" + device + "-0001", "quick", true, "registration", body), RECEPTION);
        assertThat(result.get("status").asString()).as(result.toString()).isEqualTo("APPLIED");
        String pid = result.get("entityId").asString();
        return new Patient(jdbc.queryForObject("SELECT id FROM patient.patient WHERE pid = ?", Long.class, pid), pid);
    }

    private static Map<String, Object> update(Patient p, long version, String mobile) {
        return update(p, version, mobile, null);
    }

    private static Map<String, Object> update(Patient p, long version, String mobile, String email) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("version", version);
        details.put("mobile", mobile);
        details.put("email", email);
        details.put("patientType", "PAYING");
        return Map.of("pid", p.pid(), "details", details);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> details(Map<String, Object> update) {
        return (Map<String, Object>) update.get("details");
    }

    private static Map<String, Object> withContact(Map<String, Object> update, String name) {
        details(update).put("emergencyContact",
            Map.of("name", name, "relationshipCode", relationship, "phone", "0700000009"));
        return update;
    }

    private final Map<String, String> credentials = new java.util.HashMap<>();

    private String device() {
        String name = "C" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credentials.put(name, devices.register(name, "Reception", false, "conflict-it").credential());
        return name;
    }

    private String anotherUser() {
        return String.valueOf(jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Sync conflict test') RETURNING id",
            Long.class, "conflict-" + UUID.randomUUID()));
    }

    private JsonNode uploadAfter(String device, long seq, long previousSeq, Object payload) throws Exception {
        String body = JSON.writeValueAsString(Map.of("deviceId", device, "changes", List.of(Map.of(
            "seq", seq, "previousSeq", previousSeq, "idempotencyKey", UUID.randomUUID().toString(),
            "type", "patient.update", "eventAt", "2026-12-18T08:00:00Z", "enteredAt", "2026-12-18T08:00:00Z",
            "payload", payload, "enteredBy", user))));
        HttpResponse<String> response = call("POST", "/api/v1/sync/upload", body, RECEPTION,
            "X-Device-Credential", credentials.get(device));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).get("results").get(0);
    }

    private JsonNode upload(String device, long seq, String type, Object payload, String grants) throws Exception {
        return upload(device, seq, UUID.randomUUID().toString(), type, payload, grants);
    }

    private JsonNode upload(String device, long seq, String key, String type, Object payload, String grants)
            throws Exception {
        String body = JSON.writeValueAsString(Map.of("deviceId", device, "changes", List.of(Map.of(
            "seq", seq, "idempotencyKey", key, "type", type, "eventAt", "2026-12-18T08:00:00Z",
            "enteredAt", "2026-12-18T08:00:00Z", "payload", payload, "enteredBy", user))));
        HttpResponse<String> response = call("POST", "/api/v1/sync/upload", body, grants,
            "X-Device-Credential", credentials.get(device));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).get("results").get(0);
    }

    private HttpResponse<String> call(String method, String path, String body, String grants, String... headers)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json").header("X-Test-User", user)
            .header("X-Test-Grants", grants)
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) {
            builder.headers(headers);
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> resolve(long id, Map<String, Object> body, String grants) throws Exception {
        return call("POST", BASE + "/" + id + "/resolve", JSON.writeValueAsString(body), grants);
    }

    private JsonNode detail(long id, String grants) throws Exception {
        HttpResponse<String> response = call("GET", BASE + "/" + id, null, grants);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private long idOf(String device) {
        return jdbc.queryForObject("SELECT id FROM sync.conflict WHERE device_id = ?", Long.class, device);
    }

    private int conflicts(String device) {
        return jdbc.queryForObject("SELECT count(*) FROM sync.conflict WHERE device_id = ?", Integer.class, device);
    }

    private String mobile(Patient p) {
        return jdbc.queryForObject("SELECT mobile FROM patient.patient_contact WHERE patient_id = ?", String.class,
            p.id());
    }
}
