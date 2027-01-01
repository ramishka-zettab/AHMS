package com.zettab.ahms.prescription;

import static com.zettab.ahms.prescription.PrescriptionFixtures.medicine;
import static com.zettab.ahms.prescription.PrescriptionFixtures.paper;
import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import com.zettab.ahms.sync.DeviceService;
import com.zettab.ahms.sync.TempNumbers;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-116: a prescription entered offline, uploaded later (change type {@code pharmacy.prescription}). */
class PrescriptionSyncIT extends PostgresIntegrationTest {

    private static final String TYPE = "pharmacy.prescription";
    private static final String GRANT = "prescription.enter:F,prescription.verify:F,pharmacy.dispense:F";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    @Autowired
    TempNumbers tempNumbers;

    private final Map<String, String> credentials = new java.util.HashMap<>();
    private String user;
    private String device;
    private long doctor;
    private long patient;
    private long visit;
    private long item;
    private long seq;

    @BeforeEach
    void setUp() {
        user = String.valueOf(PrescriptionFixtures.user(jdbc));
        device = newDevice();
        doctor = PrescriptionFixtures.doctor(jdbc, true);
        patient = PrescriptionFixtures.patient(jdbc);
        visit = PrescriptionFixtures.visit(jdbc, patient, doctor, day(now()));
        item = medicine(jdbc, false);
        seq = 0;
    }

    private String newDevice() {
        String name = "P" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credentials.put(name, devices.register(name, "Pharmacy", false, "rx-it").credential());
        return name;
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    private static LocalDate day(Instant instant) {
        return instant.atZone(NumberSequenceService.HOSPITAL_ZONE).toLocalDate();
    }

    private String temp(int n) {
        return "RX-" + device + "-" + String.format("%04d", n);
    }

    private Map<String, Object> payload(String pid, int n, String paperNo) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("entryKey", UUID.randomUUID().toString());
        payload.put("tempNumber", temp(n));
        payload.put("visitId", null);
        payload.put("pid", pid);
        payload.put("doctorId", doctor);
        payload.put("paperNo", paperNo);
        payload.put("noPaperNumber", paperNo == null);
        payload.put("checked", true);
        payload.put("lines", List.of(Map.of("itemId", item, "dose", "10 g", "days", 5, "qty", "50")));
        return payload;
    }

    private String pid() {
        return PrescriptionFixtures.pid(jdbc, patient);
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

    private Map<String, Object> change(Object payload) {
        return change(TYPE, payload, now());
    }

    private HttpResponse<String> send(String path, String grants, Object body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("X-Device-Credential", credentials.get(device))
            .header("X-Test-User", user).header("X-Test-Grants", grants);
        if (body != null) {
            request.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SafeVarargs
    private List<JsonNode> upload(String grants, Map<String, Object>... changes) throws Exception {
        HttpResponse<String> response = send("/api/v1/sync/upload", grants,
            Map.of("deviceId", device, "changes", List.of(changes)));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        List<JsonNode> results = new ArrayList<>();
        JSON.readTree(response.body()).get("results").forEach(results::add);
        return results;
    }

    private static String outcome(JsonNode result) {
        JsonNode code = result.get("code");
        return result.get("status").asString() + (code == null || code.isNull() ? "" : " " + code.asString());
    }

    private List<Map<String, Object>> saved(long patientId) {
        return jdbc.queryForList("SELECT rx_no, paper_no, visit_id, event_at, entered_at, entered_by FROM "
            + "clinical.prescription WHERE patient_id = ? ORDER BY id", patientId);
    }

    private String permanentOf(String temp) {
        return jdbc.queryForObject("SELECT permanent_number FROM sync.temp_number_map WHERE device_id = ? "
            + "AND temp_number = ?", String.class, device, temp);
    }

    @Test
    void anOfflineEntryIsSavedOnceAtTheTimeItHappenedAndItsTempNumberMapped() throws Exception {
        Instant yesterday = now().minus(1, ChronoUnit.DAYS);
        long then = PrescriptionFixtures.visit(jdbc, patient, doctor, day(yesterday));
        Map<String, Object> change = change(TYPE, payload(pid(), 1, paper(jdbc)), yesterday);

        JsonNode first = upload(GRANT, change).getFirst();
        JsonNode again = upload(GRANT, change).getFirst();

        assertThat(outcome(first)).isEqualTo("APPLIED");
        assertThat(again.get("replayed").asBoolean()).isTrue();
        assertThat(saved(patient)).hasSize(1);
        Map<String, Object> row = saved(patient).getFirst();
        assertThat(row.get("visit_id")).isEqualTo(then);
        assertThat(((Timestamp) row.get("event_at")).toInstant()).isEqualTo(yesterday);
        assertThat(((Timestamp) row.get("entered_at")).toInstant()).isEqualTo(yesterday);
        assertThat(row.get("entered_by")).isEqualTo(user);
        assertThat(first.get("entityId").asString()).isEqualTo(row.get("rx_no"));
        assertThat(permanentOf(temp(1))).isEqualTo(row.get("rx_no"));
    }

    @Test
    void anEntrySavedOnlineAndAlsoQueuedIsSavedOnce() throws Exception {
        Map<String, Object> online = payload(pid(), 1, paper(jdbc));
        online.put("visitId", visit);
        HttpResponse<String> response = send("/api/v1/prescriptions", GRANT, online);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);

        JsonNode result = upload(GRANT, change(online)).getFirst();

        assertThat(outcome(result)).isEqualTo("APPLIED");
        assertThat(saved(patient)).hasSize(1);
        assertThat(permanentOf(temp(1))).isEqualTo(JSON.readTree(response.body()).get("rxNo").asString());
    }

    @Test
    void aUsedPaperNumberIsRefusedAndTheChangesBehindItStillApply() throws Exception {
        String paperNo = paper(jdbc);
        List<JsonNode> results = upload(GRANT, change(payload(pid(), 1, paperNo)),
            change(payload(pid(), 2, paperNo)), change(payload(pid(), 3, null)));

        assertThat(results).extracting(PrescriptionSyncIT::outcome)
            .containsExactly("APPLIED", "REJECTED PAPER_NUMBER_USED", "APPLIED");
        assertThat(saved(patient)).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync.conflict WHERE device_id = ?", Long.class, device))
            .isZero();
    }

    @Test
    void aVisitNamedByTheComputerIsUsedOnlyForItsOwnPatient() throws Exception {
        long earlier = PrescriptionFixtures.visit(jdbc, patient, doctor, day(now()).minusDays(3));
        long someoneElses = PrescriptionFixtures.visit(jdbc, PrescriptionFixtures.patient(jdbc), doctor, day(now()));
        Map<String, Object> mine = payload(pid(), 1, null);
        mine.put("visitId", earlier);
        Map<String, Object> other = payload(pid(), 2, null);
        other.put("visitId", someoneElses);

        assertThat(upload(GRANT, change(mine), change(other))).extracting(PrescriptionSyncIT::outcome)
            .containsExactly("APPLIED", "REJECTED VISIT_NOT_FOUND");
        assertThat(saved(patient)).extracting(r -> r.get("visit_id")).containsExactly(earlier);
    }

    @Test
    void withoutAVisitThatDayWithThatDoctorOrThatPatientItIsRefused() throws Exception {
        Map<String, Object> otherDoctor = payload(pid(), 1, null);
        otherDoctor.put("doctorId", PrescriptionFixtures.doctor(jdbc, true));

        List<JsonNode> results = upload(GRANT, change(otherDoctor),
            change(TYPE, payload(pid(), 2, null), now().minus(9, ChronoUnit.DAYS)),
            change(payload("NO-SUCH-PID", 3, null)),
            change(payload("TMP-" + device + "-0009", 4, null)));

        assertThat(results).extracting(PrescriptionSyncIT::outcome).containsExactly("REJECTED VISIT_NOT_FOUND",
            "REJECTED VISIT_NOT_FOUND", "REJECTED UNKNOWN_PATIENT", "REJECTED UNKNOWN_PATIENT");
        assertThat(saved(patient)).isEmpty();
    }

    @Test
    void aTemporaryPatientNumberOfThisOrAnotherComputerIsFollowed() throws Exception {
        String own = "TMP-" + device + "-0001";
        String other = newDevice();
        String foreign = "TMP-" + other + "-0001";
        long second = PrescriptionFixtures.patient(jdbc);
        PrescriptionFixtures.visit(jdbc, second, doctor, day(now()));
        tempNumbers.map(device, "PATIENT", own, pid(), user, null);
        tempNumbers.map(other, "PATIENT", foreign, PrescriptionFixtures.pid(jdbc, second), user, null);

        assertThat(upload(GRANT, change(payload(own, 1, null)), change(payload(foreign, 2, null))))
            .extracting(PrescriptionSyncIT::outcome).containsExactly("APPLIED", "APPLIED");
        assertThat(saved(patient)).hasSize(1);
        assertThat(saved(second)).hasSize(1);
    }

    @Test
    void aTemporaryNumberUsedForASecondPrescriptionIsRefused() throws Exception {
        assertThat(upload(GRANT, change(payload(pid(), 1, null)), change(payload(pid(), 1, null))))
            .extracting(PrescriptionSyncIT::outcome)
            .containsExactly("APPLIED", "REJECTED TEMP_NUMBER_REUSED");
        assertThat(saved(patient)).hasSize(1);
    }

    @Test
    void anUncheckedOrMalformedPayloadIsRefusedAndNeverBlocksTheQueue() throws Exception {
        List<Map<String, Object>> bad = new ArrayList<>();
        for (String[] field : new String[][] {{"checked"}, {"entryKey"}, {"tempNumber"}, {"pid"}, {"doctorId"},
            {"lines"}}) {
            Map<String, Object> missing = payload(pid(), 1, null);
            missing.remove(field[0]);
            bad.add(change(missing));
        }
        Map<String, Object> wrong = Map.of("checked", false, "entryKey", "not-a-key", "tempNumber", "RX-OTHER-0001",
            "pid", "a\u0000b", "doctorId", "x", "lines", "none", "visitId", "x");
        for (Map.Entry<String, Object> field : wrong.entrySet()) {
            Map<String, Object> payload = payload(pid(), 1, null);
            payload.put(field.getKey(), field.getValue());
            bad.add(change(payload));
        }
        Map<String, Object> nullLine = payload(pid(), 1, null);
        nullLine.put("lines", java.util.Arrays.asList((Object) null));
        bad.add(change(nullLine));
        bad.add(change("not an object"));
        bad.add(change(payload(pid(), 2, null)));

        @SuppressWarnings("unchecked")
        List<JsonNode> results = upload(GRANT, bad.toArray(Map[]::new));

        assertThat(results.subList(0, results.size() - 1)).extracting(PrescriptionSyncIT::outcome)
            .containsOnly("REJECTED VALIDATION_FAILED");
        assertThat(outcome(results.getLast())).isEqualTo("APPLIED");
        assertThat(saved(patient)).hasSize(1);
    }

    @Test
    void uploadingNeedsFullEnterAndVerifyGrants() throws Exception {
        for (String grants : new String[] {"pharmacy.dispense:F", "prescription.enter:L,prescription.verify:F",
            "prescription.enter:F"}) {
            assertThat(outcome(upload(grants, change(payload(pid(), 1, null))).getFirst()))
                .isEqualTo("REJECTED FORBIDDEN");
        }
        assertThat(saved(patient)).isEmpty();
    }

    @Test
    void onlyAFullEnterGrantKeepsTheEntryDataOnAComputer() throws Exception {
        assertThat(entrySnapshot("prescription.enter:F").get("visits").toString()).contains(pid());
        assertThat(entrySnapshot("prescription.enter:L").isNull()).isTrue();
        assertThat(entrySnapshot("pharmacy.dispense:F").isNull()).isTrue();
    }

    private JsonNode entrySnapshot(String grants) throws Exception {
        device = newDevice();
        HttpResponse<String> response = send("/api/v1/sync/changes?deviceId=" + device, grants, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode modules = JSON.readTree(response.body()).get("snapshots").get("modules");
        assertThat(modules.has("prescriptionEntry")).isTrue();
        return modules.get("prescriptionEntry");
    }

    @Test
    void aDoseOfOnlyUnicodeSpacesIsRefusedNotAServerError() throws Exception {
        Map<String, Object> breaking = payload(pid(), 1, null);
        breaking.put("lines", List.of(Map.of("itemId", item, "dose", "\u2003", "days", 5, "qty", "50")));
        Map<String, Object> nonBreaking = payload(pid(), 2, null);
        nonBreaking.put("lines", List.of(Map.of("itemId", item, "dose", "\u00a0", "days", 5, "qty", "50")));

        assertThat(upload(GRANT, change(breaking), change(nonBreaking), change(payload(pid(), 3, null))))
            .extracting(PrescriptionSyncIT::outcome)
            .containsExactly("REJECTED VALIDATION_FAILED", "REJECTED VALIDATION_FAILED", "APPLIED");
        assertThat(saved(patient)).hasSize(1);
    }

    /** The snapshot sends names and numbers to a user who need not hold {@code patient.view}: it must leave a trace. */
    @Test
    void aPullIsAuditedWithACountOnlyWhenThePatientSnapshotIsSent() throws Exception {
        device = newDevice();
        String path = "/api/v1/sync/changes?deviceId=" + device;
        JsonNode first = JSON.readTree(send(path, "prescription.enter:F", null).body());
        java.util.Set<String> patients = new java.util.HashSet<>();
        first.get("snapshots").get("modules").get("prescriptionEntry").get("visits")
            .forEach(v -> patients.add(v.get("pid").asString()));

        assertThat(pullAudits()).singleElement().satisfies(details -> {
            assertThat(JSON.readTree(details).get("snapshotRecords").asString())
                .isEqualTo(String.valueOf(patients.size()));
            assertThat(details).doesNotContain(pid(), "Rx Patient");
        });

        JsonNode again = JSON.readTree(
            send(path + "&since=" + first.get("cursor").asString(), "prescription.enter:F", null).body());
        assertThat(again.get("snapshots").isNull()).isTrue();
        assertThat(pullAudits()).hasSize(1);
    }

    @Test
    void aPullWithoutThePatientSnapshotIsNotAudited() throws Exception {
        device = newDevice();
        send("/api/v1/sync/changes?deviceId=" + device, "pharmacy.dispense:F", null);

        assertThat(pullAudits()).isEmpty();
    }

    private List<String> pullAudits() {
        return jdbc.queryForList("SELECT details::text FROM audit.audit_event WHERE action = 'SYNC_PULLED' "
            + "AND entity_id = ? ORDER BY id", String.class, device);
    }
}
