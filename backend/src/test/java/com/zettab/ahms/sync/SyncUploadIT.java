package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Import(SyncTestHandlers.class)
class SyncUploadIT extends PostgresIntegrationTest {

    private static final String GRANTS = SyncTestHandlers.WRITE_PERMISSION + ":F";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    String device;
    String credential;

    @BeforeEach
    void freshDevice() {
        // Uploads are accepted only from a registered device (AHMS-155), so register a fresh one.
        device = "S" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credential = devices.register(device, "Reception", false, "sync-it").credential();
        SyncTestHandlers.APPLIED.clear();
        SyncTestHandlers.FAIL_ON_BOOM.set(false);
    }

    private static String change(long seq, String key, String type, String id) {
        return "{\"seq\":" + seq + ",\"idempotencyKey\":\"" + key + "\",\"type\":\"" + type
            + "\",\"eventAt\":\"2026-12-18T08:00:00Z\",\"enteredAt\":\"2026-12-18T08:05:00Z\","
            + "\"payload\":{\"id\":\"" + id + "\"},\"enteredBy\":\"u-sync\"}";
    }

    private String batch(String... changes) {
        return "{\"deviceId\":\"" + device + "\",\"changes\":[" + String.join(",", changes) + "]}";
    }

    private HttpResponse<String> upload(String body, String user, String grants) throws Exception {
        return upload(body, user, grants, credential);
    }

    private HttpResponse<String> upload(String body, String user, String grants, String deviceCredential)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/sync/upload"))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (deviceCredential != null) {
            request.header("X-Device-Credential", deviceCredential);
        }
        if (user != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode ok(String body) throws Exception {
        HttpResponse<String> response = upload(body, "u-sync", GRANTS);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> statuses(JsonNode response) {
        List<String> out = new ArrayList<>();
        response.get("results").forEach(r -> out.add(r.get("status").asString()));
        return out;
    }

    @Test
    void anUnregisteredOrRevokedDeviceIsRefusedAndAnAcceptedBatchMarksTheUpload() throws Exception {
        String unknown = "{\"deviceId\":\"NOSUCH1\",\"changes\":[" + change(1, "k-unknown", "test.note", "a") + "]}";
        assertThat(upload(unknown, "u-sync", GRANTS).statusCode()).isEqualTo(403);

        assertThat(jdbc.queryForObject("SELECT last_upload_at FROM sync.device WHERE short_name = ?",
            java.sql.Timestamp.class, device)).isNull();
        ok(batch(change(1, "k-mark", "test.note", "a")));
        assertThat(jdbc.queryForObject("SELECT last_upload_at FROM sync.device WHERE short_name = ?",
            java.sql.Timestamp.class, device)).isNotNull();

        jdbc.update("UPDATE sync.device SET status = 'REVOKED', revoked_at = now(), revoked_by = 'x' "
            + "WHERE short_name = ?", device);
        assertThat(upload(batch(change(2, "k-revoked", "test.note", "b")), "u-sync", GRANTS).statusCode())
            .isEqualTo(403);
    }

    @Test
    void aMissingWrongOrAnotherComputersCredentialIsRefusedAndRecordsNothing() throws Exception {
        String other = devices.register(device + "B", "Pharmacy", false, "sync-it").credential();
        String body = batch(change(1, "k-cred", "test.note", "a"));

        for (String bad : new String[] {null, "", "not-the-credential", other}) {
            assertThat(upload(body, "u-sync", GRANTS, bad).statusCode()).as(String.valueOf(bad)).isEqualTo(403);
        }
        assertNothingRecorded();
    }

    @Test
    void aChangeEnteredBySomeoneElseRefusesTheWholeBatchAndRecordsNothing() throws Exception {
        String theirs = change(2, "k-theirs", "test.note", "b").replace("\"u-sync\"", "\"u-other\"");

        assertThat(upload(batch(change(1, "k-mine", "test.note", "a"), theirs), "u-sync", GRANTS).statusCode())
            .isEqualTo(403);
        assertNothingRecorded();
    }

    @Test
    void aChangeThatDoesNotSayWhoEnteredItIsInvalid() throws Exception {
        String anonymous = change(1, "k-anon", "test.note", "a").replace(",\"enteredBy\":\"u-sync\"", "");

        assertThat(upload(batch(anonymous), "u-sync", GRANTS).statusCode()).isEqualTo(400);
        assertNothingRecorded();
    }

    /** PostgreSQL cannot store a NUL character: without this check the change is answered ERROR on every retry. */
    @Test
    void aNulCharacterInAnIdentifyingFieldRefusesTheBatchAndRecordsNothing() throws Exception {
        String good = change(1, "k1", "test.note", "a");
        for (String bad : new String[] {
            batch(good, change(2, "k\\u0000", "test.note", "b")),
            batch(good, change(2, "k2", "test.note\\u0000", "b")),
            batch(good, change(2, "k2", "test.note", "b").replace("\"u-sync\"", "\"u-sync\\u0000\"")),
            batch(good).replace(device, device + "\\u0000")}) {
            HttpResponse<String> response = upload(bad, "u-sync", GRANTS);

            assertThat(response.statusCode()).as(bad).isEqualTo(400);
            assertThat(response.body()).contains("VALIDATION_FAILED");
        }
        assertNothingRecorded();
    }

    /** Audit rows can never be changed, so one that breaks {@code ->>} would break it for good (AHMS-282). */
    @Test
    void aNulCharacterInATimeLeavesEveryAuditRowReadable() throws Exception {
        String sent = "2026-12-18T08:00:00Z";
        String entered = "2026-12-18T08:05:00Z";

        JsonNode result = ok(batch(change(1, "k1", "test.note", "a").replace(sent, "x\\u0000y"),
            change(2, "k2", "test.note", "b").replace(entered, "x\\u0000y")));

        assertThat(statuses(result)).containsExactly("REJECTED", "REJECTED");
        assertThat(jdbc.queryForList("SELECT concat(details ->> 'eventAt', ' ', details ->> 'enteredAt') "
            + "FROM audit.audit_event WHERE device_id = ? ORDER BY id", String.class, device))
            .hasSize(2).first().asString().startsWith("x\uFFFDy ");
    }

    private void assertNothingRecorded() {
        assertThat(SyncTestHandlers.APPLIED).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync.idempotency WHERE device_id = ?", Integer.class,
            device)).isZero();
    }

    @Test
    void theSameBatchSentTwiceIsStoredOnce() throws Exception {
        String body = batch(change(1, "k1", "test.note", "a"), change(2, "k2", "test.note", "b"));

        JsonNode first = ok(body);
        JsonNode second = ok(body);

        assertThat(statuses(first)).containsExactly("APPLIED", "APPLIED");
        assertThat(statuses(second)).containsExactly("APPLIED", "APPLIED");
        assertThat(second.get("results").get(0).get("replayed").asBoolean()).isTrue();
        assertThat(first.get("results").get(0).get("replayed").asBoolean()).isFalse();
        assertThat(second.get("results").get(1).get("entityId").asString()).isEqualTo("N-b");
        assertThat(SyncTestHandlers.APPLIED).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync.idempotency WHERE device_id = ?", Integer.class, device))
            .isEqualTo(2);
        assertThat(second.get("ackedSeq").asLong()).isEqualTo(2);
    }

    @Test
    void aBatchCutShortResumesFromTheLastAcknowledgedChange() throws Exception {
        ok(batch(change(1, "k1", "test.note", "a"), change(2, "k2", "test.note", "b")));

        JsonNode resumed = ok(batch(change(1, "k1", "test.note", "a"), change(2, "k2", "test.note", "b"),
            change(3, "k3", "test.note", "c"), change(4, "k4", "test.note", "d")));

        assertThat(resumed.get("results").get(0).get("replayed").asBoolean()).isTrue();
        assertThat(resumed.get("results").get(1).get("replayed").asBoolean()).isTrue();
        assertThat(resumed.get("results").get(2).get("replayed").asBoolean()).isFalse();
        assertThat(statuses(resumed)).containsExactly("APPLIED", "APPLIED", "APPLIED", "APPLIED");
        assertThat(resumed.get("ackedSeq").asLong()).isEqualTo(4);
        assertThat(SyncTestHandlers.APPLIED).extracting(c -> c.payload().get("id").asString())
            .containsExactly("a", "b", "c", "d");
    }

    @Test
    void aServerFailureMidBatchStopsThereAndTheNextUploadContinues() throws Exception {
        SyncTestHandlers.FAIL_ON_BOOM.set(true);
        String body = batch(change(1, "k1", "test.note", "a"), change(2, "k2", "test.note", "b"),
            change(3, "k3", "test.boom", "c"), change(4, "k4", "test.note", "d"));

        JsonNode cut = ok(body);

        assertThat(statuses(cut)).containsExactly("APPLIED", "APPLIED", "ERROR", "NOT_PROCESSED");
        assertThat(cut.get("ackedSeq").asLong()).isEqualTo(2);

        SyncTestHandlers.FAIL_ON_BOOM.set(false);
        JsonNode resumed = ok(body);

        assertThat(statuses(resumed)).containsExactly("APPLIED", "APPLIED", "APPLIED", "APPLIED");
        assertThat(resumed.get("ackedSeq").asLong()).isEqualTo(4);
        assertThat(SyncTestHandlers.APPLIED).hasSize(4);
    }

    @Test
    void aMissingNumberStopsTheBatchBeforeTheGap() throws Exception {
        JsonNode result = ok(batch(change(1, "k1", "test.note", "a"), change(3, "k3", "test.note", "c")));

        assertThat(statuses(result)).containsExactly("APPLIED", "NOT_PROCESSED");
        assertThat(result.get("results").get(1).get("code").asString()).isEqualTo("SEQUENCE_GAP");
        assertThat(result.get("ackedSeq").asLong()).isEqualTo(1);
    }

    @Test
    void aRefusedChangeIsFinalAndTheNextChangeStillGoesThrough() throws Exception {
        String body = batch(change(1, "k1", "test.reject", "a"), change(2, "k2", "test.note", "b"));

        JsonNode first = ok(body);
        JsonNode again = ok(body);

        assertThat(statuses(first)).containsExactly("REJECTED", "APPLIED");
        assertThat(first.get("results").get(0).get("code").asString()).isEqualTo("RULE_BROKEN");
        assertThat(statuses(again)).containsExactly("REJECTED", "APPLIED");
        assertThat(again.get("results").get(0).get("replayed").asBoolean()).isTrue();
        assertThat(SyncTestHandlers.APPLIED).hasSize(1);
        assertThat(first.get("ackedSeq").asLong()).isEqualTo(2);
    }

    @Test
    void whatARefusingModuleWroteIsRolledBackButTheRefusalIsRecorded() throws Exception {
        JsonNode result = ok(batch(change(1, "k1", "test.write-then-reject", "a"), change(2, "k2", "test.note", "b")));

        assertThat(statuses(result)).containsExactly("REJECTED", "APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public.sync_test_scratch WHERE ref = ?", Integer.class,
            device)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM sync.idempotency WHERE device_id = ? AND seq = 1",
            String.class, device)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT last_seq FROM sync.device_cursor WHERE device_id = ?", Long.class,
            device)).isEqualTo(2L);
    }

    @Test
    void aModuleServiceRefusingByItsUsualExceptionsDoesNotBlockTheQueue() throws Exception {
        JsonNode result = ok(batch(change(1, "k1", "test.invalid", "a"), change(2, "k2", "test.denied", "b"),
            change(3, "k3", "test.note", "c")));

        assertThat(statuses(result)).containsExactly("REJECTED", "REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(result.get("results").get(1).get("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(result.get("ackedSeq").asLong()).isEqualTo(3);
    }

    @Test
    void aChangeNeedsTheOwningModulesPermission() throws Exception {
        HttpResponse<String> response = upload(
            batch(change(1, "k1", "test.note", "a").replace("\"u-sync\"", "\"u-weak\"")), "u-weak", "patient.view:F");

        JsonNode result = JSON.readTree(response.body());
        assertThat(statuses(result)).containsExactly("REJECTED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(SyncTestHandlers.APPLIED).isEmpty();
    }

    @Test
    void anUnknownChangeTypeIsRefused() throws Exception {
        JsonNode result = ok(batch(change(1, "k1", "nobody.owns.this", "a")));

        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("UNKNOWN_CHANGE_TYPE");
        assertThat(statuses(result)).containsExactly("REJECTED");
    }

    @Test
    void aKeyReusedForDifferentContentIsRefused() throws Exception {
        ok(batch(change(1, "k1", "test.note", "a")));

        JsonNode result = ok(batch(change(1, "k1", "test.note", "DIFFERENT")));

        assertThat(statuses(result)).containsExactly("REJECTED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(SyncTestHandlers.APPLIED).hasSize(1);
    }

    @Test
    void aTimeFarInTheFutureIsRefused() throws Exception {
        String future = change(1, "k1", "test.note", "a").replace("2026-12-18T08:00:00Z", "2999-01-01T00:00:00Z");

        JsonNode result = ok(batch(future));

        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(SyncTestHandlers.APPLIED).isEmpty();
    }

    @Test
    void aTimeFarInThePastIsRefusedAndTheNextChangeStillApplies() throws Exception {
        // -5000 is before PostgreSQL's minimum timestamp, so storing it as sent would fail the refusal itself.
        String past = change(1, "k1", "test.note", "a").replace("2026-12-18T08:00:00Z", "-5000-01-01T00:00:00Z");

        JsonNode result = ok(batch(past, change(2, "k2", "test.note", "b")));

        assertThat(statuses(result)).containsExactly("REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(result.get("ackedSeq").asLong()).isEqualTo(2);
        assertThat(SyncTestHandlers.APPLIED).extracting(c -> c.payload().get("id").asString()).containsExactly("b");
        assertThat(jdbc.queryForObject("SELECT event_at IS NULL FROM sync.idempotency WHERE device_id = ? AND seq = 1",
            Boolean.class, device)).isTrue();
        assertThat(jdbc.queryForObject("SELECT entered_at IS NOT NULL FROM sync.idempotency "
            + "WHERE device_id = ? AND seq = 1", Boolean.class, device)).isTrue();
    }

    @Test
    void aTimeJustBeforeTheEarliestTimeIsRefusedAndTheEarliestTimeItselfIsAccepted() throws Exception {
        String before = change(1, "k1", "test.note", "a").replace("2026-12-18T08:05:00Z", "1999-12-31T23:59:59Z");
        String exactly = change(2, "k2", "test.note", "b").replace("2026-12-18T08:05:00Z", "2000-01-01T00:00:00Z");

        JsonNode result = ok(batch(before, exactly));

        assertThat(statuses(result)).containsExactly("REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(SyncTestHandlers.APPLIED).extracting(c -> c.payload().get("id").asString()).containsExactly("b");
        assertThat(jdbc.queryForObject("SELECT entered_at IS NULL FROM sync.idempotency "
            + "WHERE device_id = ? AND seq = 1", Boolean.class, device)).isTrue();
        assertThat(jdbc.queryForObject("SELECT event_at IS NOT NULL FROM sync.idempotency "
            + "WHERE device_id = ? AND seq = 1", Boolean.class, device)).isTrue();
    }

    @Test
    void aTimeBeyondWhatPostgresqlStoresIsRefusedAndTheNextChangeStillApplies() throws Exception {
        String future = change(1, "k1", "test.note", "a").replace("2026-12-18T08:00:00Z", "+300000-01-01T00:00:00Z");

        JsonNode result = ok(batch(future, change(2, "k2", "test.note", "b")));

        assertThat(statuses(result)).containsExactly("REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(result.get("ackedSeq").asLong()).isEqualTo(2);
    }

    @Test
    void anUnknownTypeWithATimeBeyondWhatPostgresqlStoresIsRefusedAndTheNextChangeStillApplies() throws Exception {
        // The time is checked before the type, so this refusal never tries to store the unstorable time.
        String unknown = change(1, "k1", "no.such.type", "a")
            .replace("2026-12-18T08:00:00Z", "-5000-01-01T00:00:00Z");

        JsonNode result = ok(batch(unknown, change(2, "k2", "test.note", "b")));

        assertThat(statuses(result)).containsExactly("REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(result.get("ackedSeq").asLong()).isEqualTo(2);
    }

    @Test
    void theDatabaseAllowsNoTimeOnlyForAnInvalidTimeRefusal() {
        String insert = "INSERT INTO sync.idempotency (device_id, idempotency_key, seq, change_type, payload_hash, "
            + "status, result_code, event_at, entered_at, received_at, user_id) "
            + "VALUES (?, ?, 1, 'test.note', repeat('a', 64), ?, ?, ?, now(), now(), 'u')";

        assertThatThrownBy(() -> jdbc.update(insert, device, "ck-applied", "APPLIED", null, null))
            .isInstanceOf(DataIntegrityViolationException.class)
            .hasMessageContaining("idempotency_time_present_unless_invalid_time");
        assertThat(jdbc.update(insert, device, "ck-invalid", "REJECTED", "INVALID_TIME", null)).isEqualTo(1);
    }

    @Test
    void theHandlerGetsBothTimesAndTheAuditRowShowsBoth() throws Exception {
        ok(batch(change(1, "k-audit-" + device, "test.note", "a")));

        ChangeContext applied = SyncTestHandlers.APPLIED.get(0);
        assertThat(applied.eventAt().toString()).isEqualTo("2026-12-18T08:00:00Z");
        assertThat(applied.enteredAt().toString()).isEqualTo("2026-12-18T08:05:00Z");
        assertThat(applied.deviceId()).isEqualTo(device);
        assertThat(applied.principal().userId()).isEqualTo("u-sync");

        String details = jdbc.queryForObject(
            "SELECT details::text FROM audit.audit_event WHERE device_id = ? AND action = 'SYNC_CHANGE_APPLIED'",
            String.class, device);
        assertThat(details).contains("2026-12-18T08:00:00Z").contains("2026-12-18T08:05:00Z")
            .contains("\"changeType\":\"test.note\"").doesNotContain("\"id\"");
        String stored = jdbc.queryForObject(
            "SELECT (event_at AT TIME ZONE 'UTC')::text || '|' || (entered_at AT TIME ZONE 'UTC')::text FROM sync.idempotency WHERE device_id = ?", String.class,
            device);
        assertThat(stored).contains("08:00:00").contains("08:05:00");
    }

    @Test
    void twoUploadsOfTheSameBatchAtOnceApplyEachChangeOnce() throws Exception {
        String body = batch(change(1, "k1", "test.note", "a"), change(2, "k2", "test.note", "b"),
            change(3, "k3", "test.note", "c"));
        CountDownLatch go = new CountDownLatch(1);
        List<CompletableFuture<JsonNode>> calls = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            calls.add(CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                    return ok(body);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        go.countDown();
        for (CompletableFuture<JsonNode> call : calls) {
            assertThat(statuses(call.get())).containsExactly("APPLIED", "APPLIED", "APPLIED");
        }

        assertThat(SyncTestHandlers.APPLIED).hasSize(3);
    }

    @Test
    void badInputIsRefusedWithTheStandardError() throws Exception {
        assertThat(upload(batch(), "u-sync", GRANTS).statusCode()).isEqualTo(400);
        assertThat(upload(batch(change(0, "k", "test.note", "a")), "u-sync", GRANTS).statusCode()).isEqualTo(400);
        assertThat(upload(batch(change(2, "k2", "test.note", "a"), change(1, "k1", "test.note", "b")), "u-sync",
            GRANTS).statusCode()).isEqualTo(400);
        assertThat(upload(batch(change(1, "k", "test.note", "a"), change(2, "k", "test.note", "b")), "u-sync",
            GRANTS).statusCode()).isEqualTo(400);
        assertThat(upload("{\"deviceId\":\" \",\"changes\":[" + change(1, "k", "test.note", "a") + "]}", "u-sync",
            GRANTS).statusCode()).isEqualTo(400);
        // A missing time is a malformed batch; only a time that is present but unreadable is refused per change.
        String noEventAt = change(1, "k", "test.note", "a").replace("\"eventAt\":\"2026-12-18T08:00:00Z\",", "");
        assertThat(upload(batch(noEventAt), "u-sync", GRANTS).statusCode()).isEqualTo(400);
        String nullEventAt = change(1, "k", "test.note", "a").replace("\"2026-12-18T08:00:00Z\"", "null");
        assertThat(upload(batch(nullEventAt), "u-sync", GRANTS).statusCode()).isEqualTo(400);
        assertThat(SyncTestHandlers.APPLIED).isEmpty();
    }

    @Test
    void aTimeBeyondWhatInstantCanReadIsRefusedPerChangeAndTheNextChangeStillApplies() throws Exception {
        String unreadable = change(1, "k1", "test.note", "a")
            .replace("2026-12-18T08:00:00Z", "-1000000001-01-01T00:00:00Z");

        JsonNode result = ok(batch(unreadable, change(2, "k2", "test.note", "b")));

        assertThat(statuses(result)).containsExactly("REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(result.get("ackedSeq").asLong()).isEqualTo(2);
        assertThat(SyncTestHandlers.APPLIED).extracting(c -> c.payload().get("id").asString()).containsExactly("b");
        assertThat(jdbc.queryForObject("SELECT event_at IS NULL FROM sync.idempotency WHERE device_id = ? AND seq = 1",
            Boolean.class, device)).isTrue();
        assertThat(jdbc.queryForObject("SELECT entered_at IS NOT NULL FROM sync.idempotency "
            + "WHERE device_id = ? AND seq = 1", Boolean.class, device)).isTrue();
        String details = jdbc.queryForObject("SELECT details::text FROM audit.audit_event "
            + "WHERE device_id = ? AND action = 'SYNC_CHANGE_REJECTED' AND entity_id = 'k1'", String.class, device);
        assertThat(details).contains("-1000000001-01-01T00:00:00Z");
    }

    @Test
    void anEnteredTimeThatIsNotATimeIsRefusedWithoutCallingTheHandler() throws Exception {
        String notATime = change(1, "k1", "test.note", "a").replace("2026-12-18T08:05:00Z", "not a time");

        JsonNode result = ok(batch(notATime, change(2, "k2", "test.note", "b")));

        assertThat(statuses(result)).containsExactly("REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(SyncTestHandlers.APPLIED).extracting(c -> c.payload().get("id").asString()).containsExactly("b");
        assertThat(jdbc.queryForObject("SELECT entered_at IS NULL FROM sync.idempotency "
            + "WHERE device_id = ? AND seq = 1", Boolean.class, device)).isTrue();
        assertThat(jdbc.queryForObject("SELECT event_at IS NOT NULL FROM sync.idempotency "
            + "WHERE device_id = ? AND seq = 1", Boolean.class, device)).isTrue();
    }

    @Test
    void aRepeatOfAChangeWithAnUnreadableTimeAnswersTheStoredRefusal() throws Exception {
        String body = batch(change(1, "k1", "test.note", "a").replace("2026-12-18T08:00:00Z", "yesterday"),
            change(2, "k2", "test.note", "b"));

        JsonNode first = ok(body);
        JsonNode again = ok(body);

        assertThat(statuses(again)).containsExactly("REJECTED", "APPLIED");
        assertThat(again.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(first.get("results").get(0).get("replayed").asBoolean()).isFalse();
        assertThat(again.get("results").get(0).get("replayed").asBoolean()).isTrue();
        assertThat(SyncTestHandlers.APPLIED).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync.idempotency WHERE device_id = ?", Integer.class,
            device)).isEqualTo(2);
    }

    @Test
    void anEmptyTimeAndANumberAsATimeAreRefusedPerChange() throws Exception {
        String empty = change(1, "k1", "test.note", "a").replace("2026-12-18T08:00:00Z", "");
        String number = change(2, "k2", "test.note", "b").replace("\"2026-12-18T08:05:00Z\"", "1766045100");

        JsonNode result = ok(batch(empty, number, change(3, "k3", "test.note", "c")));

        assertThat(statuses(result)).containsExactly("REJECTED", "REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(result.get("results").get(1).get("code").asString()).isEqualTo("INVALID_TIME");
    }

    @Test
    void anObjectOrAnArrayAsATimeIsRefusedPerChange() throws Exception {
        String object = change(1, "k1", "test.note", "a").replace("\"2026-12-18T08:00:00Z\"", "{\"a\":1}");
        String array = change(2, "k2", "test.note", "b").replace("\"2026-12-18T08:05:00Z\"",
            "[\"2026-12-18T08:05:00Z\"]");

        JsonNode result = ok(batch(object, array, change(3, "k3", "test.note", "c")));

        assertThat(statuses(result)).containsExactly("REJECTED", "REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        assertThat(result.get("results").get(1).get("code").asString()).isEqualTo("INVALID_TIME");
        String details = jdbc.queryForObject("SELECT details::text FROM audit.audit_event "
            + "WHERE device_id = ? AND action = 'SYNC_CHANGE_REJECTED' AND entity_id = 'k1'", String.class, device);
        assertThat(details).isNotNull();
    }

    @Test
    void aVeryLongTimeTextIsRefusedAndOnlyItsFirst100CharactersGoToTheAudit() throws Exception {
        String longText = "x".repeat(150);
        String change = change(1, "k1", "test.note", "a").replace("2026-12-18T08:00:00Z", longText);

        JsonNode result = ok(batch(change, change(2, "k2", "test.note", "b")));

        assertThat(statuses(result)).containsExactly("REJECTED", "APPLIED");
        assertThat(result.get("results").get(0).get("code").asString()).isEqualTo("INVALID_TIME");
        String details = jdbc.queryForObject("SELECT details::text FROM audit.audit_event "
            + "WHERE device_id = ? AND action = 'SYNC_CHANGE_REJECTED' AND entity_id = 'k1'", String.class, device);
        assertThat(details).contains("x".repeat(100)).doesNotContain("x".repeat(101));
    }

    @Test
    void anOversizeBatchIsRefused() throws Exception {
        List<String> many = new ArrayList<>();
        for (int i = 1; i <= 101; i++) {
            many.add(change(i, "k" + i, "test.note", "a"));
        }

        assertThat(upload(batch(many.toArray(String[]::new)), "u-sync", GRANTS).statusCode()).isEqualTo(400);
    }

    // ---- order per author (AHMS-273)

    /** A change that names the same author's previous number on this computer. */
    private static String after(long previousSeq, String user, long seq, String key) {
        return change(seq, key, "test.note", key).replace("\"u-sync\"", "\"" + user + "\"")
            .replace("{\"seq\":", "{\"previousSeq\":" + previousSeq + ",\"seq\":");
    }

    private JsonNode okAs(String user, String... changes) throws Exception {
        HttpResponse<String> response = upload(batch(changes), user, GRANTS);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> codes(JsonNode response) {
        List<String> out = new ArrayList<>();
        response.get("results").forEach(r -> out.add(r.get("code").isNull() ? "OK" : r.get("code").asString()));
        return out;
    }

    private long cursor() {
        return jdbc.queryForObject("SELECT last_seq FROM sync.device_cursor WHERE device_id = ?", Long.class, device);
    }

    @Test
    void aColleaguesMissingNumbersHoldUpNobodyAndAreNotAcknowledged() throws Exception {
        JsonNode theirs = okAs("u-b", after(0, "u-b", 3, "b3"));

        assertThat(statuses(theirs)).containsExactly("APPLIED");
        assertThat(theirs.get("ackedSeq").asLong()).isZero();

        JsonNode mine = okAs("u-a", after(0, "u-a", 1, "a1"), after(1, "u-a", 2, "a2"));

        assertThat(statuses(mine)).containsExactly("APPLIED", "APPLIED");
        assertThat(mine.get("ackedSeq").asLong()).isEqualTo(3);
        assertThat(cursor()).isEqualTo(3);
        assertThat(SyncTestHandlers.APPLIED).extracting(ChangeContext::seq).containsExactly(3L, 1L, 2L);
    }

    @Test
    void anAuthorsOwnGapStillStopsTheBatch() throws Exception {
        okAs("u-a", after(0, "u-a", 1, "a1"));

        JsonNode early = okAs("u-a", after(3, "u-a", 5, "a5"), after(5, "u-a", 6, "a6"));

        assertThat(statuses(early)).containsExactly("NOT_PROCESSED", "NOT_PROCESSED");
        assertThat(codes(early)).containsExactly("SEQUENCE_GAP", "EARLIER_CHANGE_STOPPED");

        JsonNode inOrder = okAs("u-a", after(1, "u-a", 3, "a3"), after(3, "u-a", 5, "a5"));

        assertThat(statuses(inOrder)).containsExactly("APPLIED", "APPLIED");
    }

    @Test
    void aReusedNumberOrARestoredProfileIsRefused() throws Exception {
        okAs("u-a", after(0, "u-a", 1, "a1"), after(1, "u-a", 4, "a4"));

        // A restored profile: the author's previous number is behind what the server settled.
        assertThat(codes(okAs("u-a", after(1, "u-a", 5, "old")))).containsExactly("SEQUENCE_ALREADY_USED");
        assertThat(codes(okAs("u-a", after(0, "u-a", 2, "restored")))).containsExactly("SEQUENCE_ALREADY_USED");
        // A number another change already holds, the author's own or a colleague's.
        assertThat(codes(okAs("u-a", after(0, "u-a", 1, "again")))).containsExactly("SEQUENCE_ALREADY_USED");
        assertThat(codes(okAs("u-b", after(0, "u-b", 4, "taken")))).containsExactly("SEQUENCE_ALREADY_USED");

        assertThat(SyncTestHandlers.APPLIED).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync.idempotency WHERE device_id = ?", Integer.class,
            device)).isEqualTo(2);
        assertThat(cursor()).isEqualTo(1);
    }

    @Test
    void aChangeThatNamesNoPreviousNumberKeepsThePerComputerRule() throws Exception {
        okAs("u-b", after(0, "u-b", 3, "b3"));

        assertThat(codes(ok(batch(change(4, "k4", "test.note", "a"))))).containsExactly("SEQUENCE_GAP");
        assertThat(statuses(ok(batch(change(1, "k1", "test.note", "a"))))).containsExactly("APPLIED");
        assertThat(codes(ok(batch(change(1, "other", "test.note", "a"))))).containsExactly("SEQUENCE_ALREADY_USED");
        // Filling the hole acknowledges the colleague's number too.
        assertThat(ok(batch(change(2, "k2", "test.note", "a"))).get("ackedSeq").asLong()).isEqualTo(3);
        assertThat(statuses(ok(batch(change(4, "k4", "test.note", "a"))))).containsExactly("APPLIED");
    }

    @Test
    void anEnormousNumberDoesNotBlockTheRestOfTheComputer() throws Exception {
        okAs("u-b", after(0, "u-b", Long.MAX_VALUE, "huge"));

        assertThat(statuses(ok(batch(change(1, "k1", "test.note", "a"))))).containsExactly("APPLIED");
        assertThat(cursor()).isEqualTo(1);
    }

    @Test
    void aPreviousNumberThatIsNotBeforeTheChangeIsInvalid() throws Exception {
        for (long previous : new long[] {-1, 2, 3}) {
            assertThat(upload(batch(after(previous, "u-sync", 2, "k")), "u-sync", GRANTS).statusCode())
                .as("previousSeq " + previous).isEqualTo(400);
        }
        assertNothingRecorded();
    }

    @Test
    void parallelUploadsWithPreviousNumbersApplyEachChangeOnce() throws Exception {
        String a = batch(after(0, "u-a", 1, "a1"), after(1, "u-a", 3, "a3"));
        String b = batch(after(0, "u-b", 2, "b2"), after(2, "u-b", 4, "b4"));
        CountDownLatch go = new CountDownLatch(1);
        List<CompletableFuture<JsonNode>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String user = i % 2 == 0 ? "u-a" : "u-b";
            String body = i % 2 == 0 ? a : b;
            calls.add(CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                    return JSON.readTree(upload(body, user, GRANTS).body());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        go.countDown();
        for (CompletableFuture<JsonNode> call : calls) {
            assertThat(statuses(call.get())).containsExactly("APPLIED", "APPLIED");
        }

        assertThat(SyncTestHandlers.APPLIED).hasSize(4);
        assertThat(cursor()).isEqualTo(4);
    }

    @Test
    void anAnonymousUploadIsRefused() throws Exception {
        assertThat(upload(batch(change(1, "k1", "test.note", "a")), null, null).statusCode()).isEqualTo(401);
    }
}
