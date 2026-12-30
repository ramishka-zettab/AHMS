package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.refdata.NewRefItem;
import com.zettab.ahms.refdata.RefLabels;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import com.zettab.ahms.sync.DeviceService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * AHMS-49: offline registration through the sync upload (change type {@code patient.register}). Data is synthetic:
 * random letters for names, random digits for phones, and reference codes made up here.
 */
class PatientRegisterSyncIT extends PostgresIntegrationTest {

    private static final String REC = "patient.create:F";
    private static final String NURSE = "patient.view:F,consultation.view:L,bed.allocate:F,nursing.note:F,"
        + "vitals.record:F,mar.administer:F,dayprint.print:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String EVENT_AT = "2026-12-18T08:00:00Z";

    private static String city;

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    @Autowired
    ReferenceDataService refData;

    String user;
    String device;
    String credential;

    @BeforeEach
    void setUp() {
        user = String.valueOf(jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Sync registration test') RETURNING id",
            Long.class, "regsync-" + UUID.randomUUID()));
        device = "R" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credential = devices.register(device, "Reception", false, "reg-it").credential();
        if (city == null) {
            city = "Z" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
            refData.addItem("city", new NewRefItem(city, new RefLabels("Test item", null, null), null), "it", null);
        }
    }

    private static String letters() {
        StringBuilder name = new StringBuilder("Zs");
        for (int i = 0; i < 12; i++) {
            name.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        return name.toString();
    }

    private static String mobile() {
        return "07" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
    }

    private static LocalDate uniqueDob() {
        // Inside the validator's 150-year bound, and away from today so no guardian is needed.
        return LocalDate.of(1890, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(0, 40_000));
    }

    private Map<String, Object> full(String firstName, LocalDate dob) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("firstName", firstName);
        body.put("lastName", letters());
        body.put("sexCode", "MALE");
        body.put("dateOfBirth", dob.toString());
        body.put("language", "EN");
        body.put("patientType", "PAYING");
        body.put("mobile", mobile());
        body.put("cityCode", city);
        body.put("emergencyContact", Map.of("name", "Contact", "relationshipCode", "SPOUSE", "phone", mobile()));
        body.put("allergyStatus", "NONE_KNOWN");
        body.put("privacyNotice", Map.of("signed", true, "signedBy", "PATIENT"));
        return body;
    }

    private static Map<String, Object> quickBody(String firstName) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("firstName", firstName);
        body.put("sexCode", "MALE");
        body.put("ageYears", 30);
        body.put("mobile", mobile());
        body.put("language", "EN");
        body.put("patientType", "NON_PAYING");
        body.put("privacyNotice", Map.of("signed", true, "signedBy", "PATIENT"));
        return body;
    }

    private String temp(int n) {
        return "TMP-" + device + "-" + String.format("%04d", n);
    }

    private static String change(long seq, Object payload) {
        return change(seq, UUID.randomUUID().toString(), payload);
    }

    private static String change(long seq, String key, Object payload) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("seq", seq);
        change.put("idempotencyKey", key);
        change.put("type", "patient.register");
        change.put("eventAt", EVENT_AT);
        change.put("enteredAt", "2026-12-18T08:05:00Z");
        change.put("payload", payload);
        return JSON.writeValueAsString(change);
    }

    private static Map<String, Object> payload(String tempNumber, boolean quick, Object registration) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tempNumber", tempNumber);
        payload.put("quick", quick);
        payload.put("registration", registration);
        return payload;
    }

    private JsonNode upload(String grants, String... changes) throws Exception {
        // The helper that builds a change is static, so the author is filled in here.
        String authored = String.join(",", changes).replace("\"seq\":", "\"enteredBy\":\"" + user + "\",\"seq\":");
        String body = "{\"deviceId\":\"" + device + "\",\"changes\":[" + authored + "]}";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/sync/upload"))
            .header("Content-Type", "application/json")
            .header("X-Test-User", user).header("X-Test-Grants", grants)
            .header("X-Device-Credential", credential)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static JsonNode result(JsonNode response, int index) {
        return response.get("results").get(index);
    }

    private int patientsNamed(String firstName) {
        return jdbc.queryForObject("SELECT count(*) FROM patient.patient WHERE first_name = ?", Integer.class,
            firstName);
    }

    private int mappingsForDevice() {
        return jdbc.queryForObject("SELECT count(*) FROM sync.temp_number_map WHERE device_id = ?", Integer.class,
            device);
    }

    /** An entry queued before AHMS-68 has no relationship and no notice version; it must not be lost on upload. */
    @Test
    void aGuardianEntryQueuedBeforeTheRelationshipWasAskedForIsStillRegistered() throws Exception {
        String name = letters();
        Map<String, Object> child = quickBody(name);
        child.put("ageYears", 10);
        child.put("privacyNotice", Map.of("signed", true, "signedBy", "GUARDIAN", "guardianName", "Guardian Name"));

        JsonNode r = result(upload(REC, change(1, payload(temp(1), true, child))), 0);

        assertThat(r.get("status").asString()).as(r.toString()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForMap("SELECT c.guardian_relationship_code, c.notice_version FROM patient.consent c "
            + "JOIN patient.patient p ON p.id = c.patient_id WHERE p.first_name = ?", name))
            .containsEntry("guardian_relationship_code", null).containsEntry("notice_version", null);
    }

    /** A computer that shows a version names it, so an entry from it must say how the guardian is related. */
    @Test
    void anOfflineEntryThatNamesAVersionStillNeedsTheRelationship() throws Exception {
        Map<String, Object> child = quickBody(letters());
        child.put("ageYears", 10);
        child.put("privacyNotice", Map.of("signed", true, "signedBy", "GUARDIAN", "guardianName", "Guardian Name",
            "noticeVersion", 1));

        JsonNode r = result(upload(REC, change(1, payload(temp(1), true, child))), 0);

        assertThat(r.get("status").asString()).as(r.toString()).isEqualTo("REJECTED");
    }

    @Test
    void anOfflineRegistrationGetsAPidAndAMapping() throws Exception {
        String name = letters();

        JsonNode r = result(upload(REC, change(1, payload(temp(1), false, full(name, uniqueDob())))), 0);

        assertThat(r.get("status").asString()).as(r.toString()).isEqualTo("APPLIED");
        String pid = r.get("entityId").asString();
        assertThat(pid).matches("^PID\\d{6,}$");
        long id = jdbc.queryForObject("SELECT id FROM patient.patient WHERE pid = ? AND first_name = ?", Long.class,
            pid, name);
        assertThat(jdbc.queryForObject("SELECT permanent_number FROM sync.temp_number_map "
            + "WHERE device_id = ? AND temp_number = ?", String.class, device, temp(1))).isEqualTo(pid);
        assertThat(jdbc.queryForMap("SELECT device_id, details->>'offline' AS offline FROM audit.audit_event "
            + "WHERE action = 'PATIENT_REGISTERED' AND entity_id = ?", String.valueOf(id)))
            .containsEntry("device_id", device).containsEntry("offline", "true");
        assertThat(jdbc.queryForObject("SELECT signed_at FROM patient.consent WHERE patient_id = ?",
            OffsetDateTime.class, id).withOffsetSameInstant(ZoneOffset.UTC))
            .isEqualTo(OffsetDateTime.parse(EVENT_AT));
    }

    @Test
    void anOfflineQuickRegistrationIsNotRecorded() throws Exception {
        String name = letters();

        JsonNode r = result(upload(REC, change(1, payload(temp(1), true, quickBody(name)))), 0);

        assertThat(r.get("status").asString()).as(r.toString()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForMap("SELECT quick_registered, allergy_status FROM patient.patient WHERE pid = ?",
            r.get("entityId").asString()))
            .containsEntry("quick_registered", true).containsEntry("allergy_status", "NOT_RECORDED");
    }

    @Test
    void anInvalidRegistrationIsRejectedAndLeavesNothing() throws Exception {
        String name = letters();
        Map<String, Object> body = full(name, uniqueDob());
        body.put("mobile", "071234567");

        JsonNode r = result(upload(REC, change(1, payload(temp(1), false, body))), 0);

        assertThat(r.get("status").asString()).isEqualTo("REJECTED");
        assertThat(r.get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(patientsNamed(name)).isZero();
        assertThat(mappingsForDevice()).isZero();
    }

    @Test
    void aMalformedPayloadIsRejectedNotAServerError() throws Exception {
        Map<String, Object> badDate = full(letters(), uniqueDob());
        badDate.put("dateOfBirth", "notadate");
        Map<String, Object> nul = full(letters(), uniqueDob());
        nul.put("address", "1 Test\u0000Road");
        Map<String, Object> longGuardian = full(letters(), uniqueDob());
        longGuardian.put("privacyNotice", Map.of("signed", true, "signedBy", "PATIENT", "guardianName",
            "x".repeat(201)));
        Map<String, Object> ancient = full(letters(), LocalDate.of(-5000, 1, 1));
        String name = letters();

        JsonNode response = upload(REC,
            change(1, payload(temp(1), false, "x")),
            change(2, payload(temp(2), false, badDate)),
            change(3, payload(temp(3), false, nul)),
            change(4, payload(temp(4), false, longGuardian)),
            change(5, payload(temp(5), false, ancient)),
            change(6, payload(temp(6), false, full(name, uniqueDob()))));

        for (int i = 0; i < 5; i++) {
            assertThat(result(response, i).get("status").asString()).as("change %d", i + 1).isEqualTo("REJECTED");
            assertThat(result(response, i).get("code").asString()).as("change %d", i + 1)
                .isEqualTo("VALIDATION_FAILED");
        }
        assertThat(result(response, 5).get("status").asString()).isEqualTo("APPLIED");
        assertThat(patientsNamed(name)).isEqualTo(1);
    }

    @Test
    void theSameBatchSentTwiceMakesOnePatient() throws Exception {
        String name = letters();
        String change = change(1, "key-" + UUID.randomUUID(), payload(temp(1), false, full(name, uniqueDob())));

        upload(REC, change);
        JsonNode again = result(upload(REC, change), 0);

        assertThat(again.get("status").asString()).isEqualTo("APPLIED");
        assertThat(again.get("replayed").asBoolean()).isTrue();
        assertThat(patientsNamed(name)).isEqualTo(1);
        assertThat(mappingsForDevice()).isEqualTo(1);
    }

    @Test
    void aReusedTemporaryNumberIsRefused() throws Exception {
        String second = letters();
        upload(REC, change(1, payload(temp(1), false, full(letters(), uniqueDob()))));

        JsonNode r = result(upload(REC, change(2, payload(temp(1), false, full(second, uniqueDob())))), 0);

        assertThat(r.get("status").asString()).isEqualTo("REJECTED");
        assertThat(r.get("code").asString()).isEqualTo("TEMP_NUMBER_REUSED");
        assertThat(patientsNamed(second)).isZero();
    }

    /** sync.temp_number_map refuses temp = permanent; that must be a rejection, not a server error that stops the queue. */
    @Test
    void aTemporaryNumberEqualToTheNewPidIsRejectedNotAServerError(@Autowired NumberSequenceService numbers)
            throws Exception {
        String nextPid = numbers.list().stream().filter(s -> s.docType().equals("PATIENT")).findFirst()
            .orElseThrow().next();
        String name = letters();
        String after = letters();

        JsonNode response = upload(REC,
            change(1, payload(nextPid, false, full(name, uniqueDob()))),
            change(2, payload(temp(2), false, full(after, uniqueDob()))));

        assertThat(result(response, 0).get("status").asString()).as(response.toString()).isEqualTo("REJECTED");
        assertThat(result(response, 0).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(patientsNamed(name)).isZero();
        assertThat(result(response, 1).get("status").asString()).isEqualTo("APPLIED");
    }

    @Test
    void anUploaderWithoutPatientCreateIsRefused() throws Exception {
        String name = letters();

        JsonNode r = result(upload(NURSE, change(1, payload(temp(1), false, full(name, uniqueDob())))), 0);

        assertThat(r.get("status").asString()).isEqualTo("REJECTED");
        assertThat(r.get("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(patientsNamed(name)).isZero();
    }

    @Test
    void theDuplicateCheckRunsAfterUpload(@Autowired PatientRegistrationService service) throws Exception {
        String name = letters();
        LocalDate dob = uniqueDob();
        Map<String, Object> online = full(name, dob);
        long first = service.register(JSON.convertValue(online, RegisterPatientRequest.class), user, null).id();

        Map<String, Object> offline = full(name, dob);
        JsonNode r = result(upload(REC, change(1, payload(temp(1), false, offline))), 0);
        assertThat(r.get("status").asString()).as(r.toString()).isEqualTo("APPLIED");
        long second = jdbc.queryForObject("SELECT id FROM patient.patient WHERE pid = ?", Long.class,
            r.get("entityId").asString());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.duplicate_flag "
            + "WHERE least(patient_id, candidate_patient_id) = ? AND greatest(patient_id, candidate_patient_id) = ?",
            Integer.class, Math.min(first, second), Math.max(first, second))).isEqualTo(1);
        assertThat(List.of(first, second)).doesNotHaveDuplicates();
    }
}
