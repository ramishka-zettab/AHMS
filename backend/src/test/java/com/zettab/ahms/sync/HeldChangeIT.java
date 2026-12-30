package com.zettab.ahms.sync;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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

/**
 * AHMS-273: the server holds an entry it was given as a sealed copy. {@code nurse} is the author, {@code clerk} the
 * colleague signed in at the computer. Data is synthetic.
 */
@Import(SyncTestHandlers.class)
class HeldChangeIT extends PostgresIntegrationTest {

    private static final String AUTHOR = "u-author";
    private static final String SENDER = "u-sender";
    private static final String GRANTS = SyncTestHandlers.WRITE_PERMISSION + ":F";
    private static final String EVENT_AT = "2026-12-18T08:00:00Z";
    private static final String ENTERED_AT = "2026-12-18T08:05:00Z";
    private static final String SECRET = "Zsynthetic-secret-name";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    @Autowired
    RecoveryKeys recoveryKeys;

    @Autowired
    TempNumbers tempNumbers;

    String device;
    String credential;

    @BeforeEach
    void freshDevice() {
        device = "H" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credential = devices.register(device, "Reception", false, "held-it").credential();
        SyncTestHandlers.APPLIED.clear();
        SyncTestHandlers.FAIL_ON_BOOM.set(false);
    }

    private static Map<String, Object> entry(String type, Map<String, ?> payload, long previousSeq) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", type);
        entry.put("payload", payload);
        entry.put("eventAt", EVENT_AT);
        entry.put("enteredAt", ENTERED_AT);
        entry.put("previousSeq", previousSeq);
        return entry;
    }

    private static Map<String, Object> note(String id, long previousSeq) {
        return entry("test.note", Map.of("id", id), previousSeq);
    }

    private SealedCopy seal(long seq, String key, String author, Object plaintext) {
        return SealedCopies.seal(recoveryKeys.current().orElseThrow(),
            new SealedCopy.Binding(device, seq, key, author), JSON.writeValueAsString(plaintext).getBytes(UTF_8));
    }

    /** What a computer sends for an entry it cannot read: the numbers, the author and the copy. */
    private static Map<String, Object> copy(long seq, String key, String author, SealedCopy sealed) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("seq", seq);
        change.put("idempotencyKey", key);
        change.put("enteredBy", author);
        change.put("sealed", sealed);
        return change;
    }

    private Map<String, Object> copy(long seq, String key, Map<String, Object> entry) {
        return copy(seq, key, AUTHOR, seal(seq, key, AUTHOR, entry));
    }

    /** The same entry uploaded readably. */
    private static Map<String, Object> readable(long seq, String key, String author, Map<String, Object> entry) {
        Map<String, Object> change = new LinkedHashMap<>(entry);
        change.put("seq", seq);
        change.put("idempotencyKey", key);
        change.put("enteredBy", author);
        return change;
    }

    private HttpResponse<String> post(String user, Object... changes) throws Exception {
        String body = JSON.writeValueAsString(Map.of("deviceId", device, "changes", List.of(changes)));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/sync/upload"))
            .header("Content-Type", "application/json").header("X-Device-Credential", credential)
            .header("X-Test-User", user).header("X-Test-Grants", GRANTS)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode ok(String user, Object... changes) throws Exception {
        HttpResponse<String> response = post(user, changes);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    /** Each result as {@code STATUS} or {@code STATUS:CODE}. */
    private static List<String> answers(JsonNode response) {
        List<String> out = new ArrayList<>();
        response.get("results").forEach(r -> out.add(r.get("status").asString()
            + (r.get("code").isNull() ? "" : ":" + r.get("code").asString())));
        return out;
    }

    private Map<String, Object> held(String key) {
        return jdbc.queryForMap("SELECT author_id, sender_id, change_type, seq, temp_number, status, settled_by, "
            + "result_code, entity_id, sealed_copy::text AS sealed_copy, "
            + "to_char(event_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS event_at, "
            + "to_char(entered_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS entered_at "
            + "FROM sync.held_change WHERE device_id = ? AND idempotency_key = ?", device, key);
    }

    private List<SealedCopy> storedCopies(String key) {
        return jdbc.queryForList("SELECT sealed_copy::text FROM sync.held_change "
            + "WHERE device_id = ? AND idempotency_key = ?", String.class, device, key).stream()
            .map(text -> JSON.readValue(text, SealedCopy.class)).toList();
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE device_id = ?", Integer.class, device);
    }

    private void assertNothingRecorded() {
        assertThat(count("sync.held_change")).isZero();
        assertThat(count("sync.idempotency")).isZero();
        assertThat(SyncTestHandlers.APPLIED).isEmpty();
    }

    @Test
    void aColleaguesChangeWithoutACopyStillRefusesTheBatch() throws Exception {
        HttpResponse<String> response = post(SENDER, copy(1, "k1", note("a", 0)),
            readable(2, "k2", AUTHOR, note("b", 1)));

        assertThat(response.statusCode()).isEqualTo(403);
        assertNothingRecorded();
    }

    @Test
    void aColleaguesCopyIsHeldAndNothingReadableIsKept() throws Exception {
        SealedCopy sealed = seal(1, "k1", AUTHOR, entry("test.note", Map.of("id", SECRET), 0));
        Map<String, Object> change = copy(1, "k1", AUTHOR, sealed);
        // Readable fields beside a colleague's copy are not verified, so they are not used.
        change.put("type", "test.reject");
        change.put("payload", Map.of("id", "forged"));
        change.put("eventAt", "2020-01-01T00:00:00Z");
        change.put("enteredAt", "2020-01-01T00:00:00Z");
        change.put("previousSeq", 0);

        JsonNode response = ok(SENDER, change);

        assertThat(answers(response)).containsExactly("HELD");
        assertThat(response.get("results").get(0).get("entityId").isNull()).isTrue();
        assertThat(response.get("ackedSeq").asLong()).isZero();
        assertThat(held("k1")).containsEntry("author_id", AUTHOR).containsEntry("sender_id", SENDER)
            .containsEntry("change_type", "test.note").containsEntry("status", "OPEN")
            .containsEntry("event_at", EVENT_AT).containsEntry("entered_at", ENTERED_AT)
            .containsEntry("temp_number", null);
        assertThat(JSON.readValue((String) held("k1").get("sealed_copy"), SealedCopy.class)).isEqualTo(sealed);
        assertThat(count("sync.idempotency")).isZero();
        assertThat(SyncTestHandlers.APPLIED).isEmpty();
        Map<String, Object> audit = jdbc.queryForMap(
            "SELECT user_id, action, entity_id, details::text AS details FROM audit.audit_event WHERE device_id = ?",
            device);
        assertThat(audit).containsEntry("user_id", SENDER).containsEntry("action", "SYNC_CHANGE_HELD")
            .containsEntry("entity_id", "k1");
        assertThat((String) audit.get("details")).contains(AUTHOR).contains("test.note").doesNotContain(SECRET);
    }

    @Test
    void anUnreadableTimeInTheCopyIsHeldWithoutCopyingItAnywhere() throws Exception {
        Map<String, Object> entry = note("a", 0);
        entry.put("eventAt", Map.of("note", SECRET));

        assertThat(answers(ok(SENDER, copy(1, "k1", entry)))).containsExactly("HELD");

        assertThat(held("k1")).containsEntry("event_at", null).containsEntry("entered_at", ENTERED_AT);
        assertThat(jdbc.queryForObject("SELECT details::text FROM audit.audit_event WHERE device_id = ?",
            String.class, device)).doesNotContain(SECRET);
    }

    @Test
    void theSameCopyAgainIsAnsweredWithoutASecondRowOrAudit() throws Exception {
        Map<String, Object> change = copy(1, "k1", note("a", 0));
        ok(SENDER, change);

        JsonNode again = ok(SENDER, change);

        assertThat(answers(again)).containsExactly("HELD");
        assertThat(again.get("results").get(0).get("replayed").asBoolean()).isTrue();
        assertThat(count("sync.held_change")).isEqualTo(1);
        assertThat(count("audit.audit_event")).isEqualTo(1);
    }

    @Test
    void aForgedRowNeverStopsTheRealCopyFromBeingStored() throws Exception {
        // Forged in the author's name: on the same key and number, the same number only, and the same key only.
        ok(SENDER, copy(1, "k1", note("forged", 0)));
        ok(SENDER, copy(2, "other", note("forged", 1)));
        ok(SENDER, copy(9, "k2", note("forged", 1)));
        SealedCopy first = seal(1, "k1", AUTHOR, note("a", 0));
        SealedCopy second = seal(2, "k2", AUTHOR, note("b", 1));

        JsonNode response = ok(SENDER, copy(1, "k1", AUTHOR, first), copy(2, "k2", AUTHOR, second));

        assertThat(answers(response)).containsExactly("HELD", "HELD");
        assertThat(response.get("results").get(0).get("replayed").asBoolean()).isFalse();
        assertThat(storedCopies("k1")).hasSize(2).contains(first);
        assertThat(storedCopies("k2")).hasSize(2).contains(second);

        JsonNode again = ok(SENDER, copy(1, "k1", AUTHOR, first));

        assertThat(again.get("results").get(0).get("replayed").asBoolean()).isTrue();
        assertThat(count("sync.held_change")).isEqualTo(5);
        assertThat(count("audit.audit_event")).isEqualTo(5);
    }

    @Test
    void theAuthorsUploadSettlesEveryOpenRowOfTheirsUnderTheKeyAndNobodyElses() throws Exception {
        ok(SENDER, copy(1, "k1", note("a", 0)));
        ok(SENDER, copy(1, "k1", note("forged", 0)));
        ok(SENDER, copy(7, "k1", note("forged", 0)));
        ok(SENDER, copy(1, "k1", SENDER, seal(1, "k1", SENDER, note("x", 0))));

        assertThat(answers(ok(AUTHOR, readable(1, "k1", AUTHOR, note("a", 0))))).containsExactly("APPLIED");

        assertThat(jdbc.queryForList("SELECT author_id || ' ' || status || ' ' || (sealed_copy IS NULL) "
            + "FROM sync.held_change WHERE device_id = ? ORDER BY author_id, seq", String.class, device))
            .containsExactly(AUTHOR + " BY_AUTHOR true", AUTHOR + " BY_AUTHOR true", AUTHOR + " BY_AUTHOR true",
                SENDER + " OPEN false");
    }

    @Test
    void aCopyOnASettledNumberIsRefused() throws Exception {
        ok(AUTHOR, readable(1, "k1", AUTHOR, note("a", 0)));

        assertThat(answers(ok(SENDER, copy(1, "other", note("x", 0)))))
            .containsExactly("REJECTED:SEQUENCE_ALREADY_USED");
        assertThat(count("sync.held_change")).isZero();
    }

    @Test
    void anOpenHeldNumberLetsItsAuthorsSeriesContinue() throws Exception {
        assertThat(answers(ok(SENDER, copy(3, "k3", note("c", 1))))).containsExactly("NOT_PROCESSED:SEQUENCE_GAP");
        assertNothingRecorded();

        assertThat(answers(ok(SENDER, copy(1, "k1", note("a", 0)), copy(3, "k3", note("c", 1)))))
            .containsExactly("HELD", "HELD");

        assertThat(answers(ok(AUTHOR, readable(4, "k4", AUTHOR, note("d", 2)))))
            .containsExactly("NOT_PROCESSED:SEQUENCE_GAP");
        assertThat(answers(ok(AUTHOR, readable(4, "k4", AUTHOR, note("d", 3))))).containsExactly("APPLIED");
        // The settled number is now past the held ones, which no longer count.
        assertThat(answers(ok(AUTHOR, readable(5, "k5", AUTHOR, note("e", 3)))))
            .containsExactly("REJECTED:SEQUENCE_ALREADY_USED");
    }

    /* A held row is unverified: anyone on the computer can seal an entry in another user's name. */

    @Test
    void aForgedCopyWithAHugeNumberChangesNothingForTheAuthor() throws Exception {
        assertThat(answers(ok(SENDER, copy(1_000_000, "forged", note("x", 0))))).containsExactly("HELD");

        assertThat(answers(ok(AUTHOR, readable(1, "k1", AUTHOR, note("a", 0)),
            readable(2, "k2", AUTHOR, note("b", 1))))).containsExactly("APPLIED", "APPLIED");
        assertThat(answers(ok(SENDER, copy(3, "k3", note("c", 2))))).containsExactly("HELD");
    }

    @Test
    void aForgedCopyOnTheAuthorsNextNumberDoesNotRefuseTheirUpload() throws Exception {
        ok(AUTHOR, readable(1, "k1", AUTHOR, note("a", 0)));
        ok(SENDER, copy(2, "forged", note("x", 1)));
        ok(SENDER, copy(3, "forged-too", note("y", 2)));

        assertThat(answers(ok(AUTHOR, readable(2, "k2", AUTHOR, note("b", 1)),
            readable(3, "k3", AUTHOR, note("c", 2))))).containsExactly("APPLIED", "APPLIED");

        Map<String, Object> noPrevious = readable(4, "k4", AUTHOR, note("d", 0));
        noPrevious.remove("previousSeq");
        ok(SENDER, copy(4, "forged-again", note("z", 3)));
        assertThat(answers(ok(AUTHOR, noPrevious))).containsExactly("APPLIED");
    }

    @Test
    void aForgedCopyWithTheAuthorsKeyDoesNotRefuseTheirUpload() throws Exception {
        ok(SENDER, copy(7, "k1", note("x", 0)));

        assertThat(answers(ok(AUTHOR, readable(1, "k1", AUTHOR, note("a", 0))))).containsExactly("APPLIED");

        assertThat(held("k1")).containsEntry("status", "BY_AUTHOR").containsEntry("sealed_copy", null);
        assertThat(answers(ok(AUTHOR, readable(1, "k1", AUTHOR, note("a", 0))))).containsExactly("APPLIED");
    }

    @Test
    void anotherUsersUploadUnderTheSameKeyLeavesTheAuthorsCopyAlone() throws Exception {
        ok(SENDER, copy(1, "k1", note("a", 0)));

        assertThat(answers(ok(SENDER, readable(2, "k1", SENDER, note("x", 0))))).containsExactly("APPLIED");

        assertThat(held("k1")).containsEntry("status", "OPEN");
        assertThat(held("k1").get("sealed_copy")).isNotNull();
        assertThat(answers(ok(SENDER, readable(2, "k1", SENDER, note("changed", 0)))))
            .containsExactly("REJECTED:IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void aForgedRegistrationDoesNotHoldBackTheRealOneNorWhatFollowsIt() throws Exception {
        String temp = "TMP-" + device + "-0001";
        ok(SENDER, copy(1, "forged", SENDER, seal(1, "forged", SENDER,
            entry("test.register", Map.of("tempNumber", temp), 0))));

        Map<String, Object> real = readable(2, "k2", AUTHOR, entry("test.register", Map.of("tempNumber", temp), 0));
        assertThat(answers(ok(AUTHOR, real))).containsExactly("APPLIED");
        // The real registration has its permanent number (the test handler does not map it itself).
        tempNumbers.map(device, "PATIENT", temp, "PID-" + device, AUTHOR, null);

        assertThat(answers(ok(AUTHOR, readable(3, "k3", AUTHOR, entry("test.note", Map.of("id", temp), 2)))))
            .containsExactly("APPLIED");
    }

    @Test
    void theAuthorsOwnUploadSettlesAHeldChangeEvenWithLaterOnesHeld() throws Exception {
        ok(SENDER, copy(1, "k1", note("a", 0)), copy(2, "k2", note("b", 1)));

        // The readable content is not compared with the copy: the author's own upload is what counts.
        JsonNode first = ok(AUTHOR, readable(1, "k1", AUTHOR, note("a-as-typed", 0)));

        assertThat(answers(first)).containsExactly("APPLIED");
        assertThat(first.get("results").get(0).get("entityId").asString()).isEqualTo("N-a-as-typed");
        assertThat(first.get("ackedSeq").asLong()).isEqualTo(1);
        assertThat(SyncTestHandlers.APPLIED).singleElement()
            .satisfies(c -> assertThat(c.principal().userId()).isEqualTo(AUTHOR));
        assertThat(held("k1")).containsEntry("status", "BY_AUTHOR").containsEntry("settled_by", AUTHOR)
            .containsEntry("entity_id", "N-a-as-typed").containsEntry("sealed_copy", null);
        assertThat(held("k2")).containsEntry("status", "OPEN");
    }

    @Test
    void aRefusalOfTheAuthorsOwnUploadAlsoSettlesTheHeldChange() throws Exception {
        ok(SENDER, copy(1, "k1", entry("test.reject", Map.of("id", "a"), 0)));

        assertThat(answers(ok(AUTHOR, readable(1, "k1", AUTHOR, entry("test.reject", Map.of("id", "a"), 0)))))
            .containsExactly("REJECTED:RULE_BROKEN");

        assertThat(held("k1")).containsEntry("status", "BY_AUTHOR").containsEntry("result_code", "RULE_BROKEN");
    }

    @Test
    void aServerFailureLeavesTheHeldChangeOpen() throws Exception {
        Map<String, Object> entry = entry("test.boom", Map.of("id", "a"), 0);
        ok(SENDER, copy(1, "k1", entry));
        SyncTestHandlers.FAIL_ON_BOOM.set(true);

        assertThat(answers(ok(AUTHOR, readable(1, "k1", AUTHOR, entry)))).containsExactly("ERROR:SERVER_ERROR");

        assertThat(held("k1")).containsEntry("status", "OPEN");
    }

    @Test
    void theAuthorsOwnHeldEntryStillAppliesAfterALaterOneOfTheirs() throws Exception {
        ok(SENDER, copy(1, "k1", note("a", 0)), copy(2, "k2", note("b", 1)));
        assertThat(answers(ok(AUTHOR, readable(3, "k3", AUTHOR, note("c", 2))))).containsExactly("APPLIED");

        assertThat(answers(ok(AUTHOR, readable(1, "k1", AUTHOR, note("a", 0)),
            readable(2, "k2", AUTHOR, note("b", 1))))).containsExactly("APPLIED", "APPLIED");

        assertThat(held("k1")).containsEntry("status", "BY_AUTHOR");
        assertThat(held("k2")).containsEntry("status", "BY_AUTHOR");
    }

    @Test
    void aHeldEntryWhoseNumberWasSettledSinceIsNotApplied() throws Exception {
        ok(SENDER, copy(1, "stale", note("a", 0)));
        ok(AUTHOR, readable(1, "k1", AUTHOR, note("b", 0)));

        assertThat(answers(ok(AUTHOR, readable(1, "stale", AUTHOR, note("a", 0)))))
            .containsExactly("REJECTED:SEQUENCE_ALREADY_USED");
        assertThat(SyncTestHandlers.APPLIED).hasSize(1);
    }

    @Test
    void aSealedCopyOverTheSizeLimitIsRefused() throws Exception {
        SealedCopy good = seal(1, "k1", AUTHOR, note("a", 0));
        String huge = "A".repeat(65_536);
        for (SealedCopy big : new SealedCopy[] {
                new SealedCopy(good.keyId(), good.wrappedKey(), good.iv(), huge),
                new SealedCopy(huge, good.wrappedKey(), good.iv(), good.data()),
                new SealedCopy(good.keyId(), huge, good.iv(), good.data()),
                new SealedCopy(good.keyId(), good.wrappedKey(), huge, good.data())}) {
            HttpResponse<String> response = post(SENDER, copy(1, "k1", AUTHOR, big));
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(response.body()).contains("changes[0].sealed").doesNotContain("AAAAAAAAAA");
        }
        Map<String, Object> own = readable(1, "k1", SENDER, note("a", 0));
        own.put("sealed", new SealedCopy(good.keyId(), good.wrappedKey(), good.iv(), huge));
        assertThat(post(SENDER, own).statusCode()).isEqualTo(400);
        assertNothingRecorded();

        // Far more than a registration holds is still accepted.
        assertThat(answers(ok(SENDER, copy(1, "k1", note("x".repeat(30_000), 0))))).containsExactly("HELD");
    }

    @Test
    void aCopySentAfterTheAuthorUploadedAnswersAsStoredAndNamesTheRecordOnlyToTheAuthor() throws Exception {
        Map<String, Object> change = copy(1, "k1", note("a", 0));
        ok(SENDER, change);
        ok(AUTHOR, readable(1, "k1", AUTHOR, note("a", 0)));

        JsonNode sender = ok(SENDER, change);
        JsonNode author = ok(AUTHOR, change);

        assertThat(answers(sender)).containsExactly("APPLIED");
        assertThat(sender.get("results").get(0).get("replayed").asBoolean()).isTrue();
        assertThat(sender.get("results").get(0).get("entityId").isNull()).isTrue();
        assertThat(author.get("results").get(0).get("entityId").asString()).isEqualTo("N-a");
        assertThat(SyncTestHandlers.APPLIED).hasSize(1);
    }

    /** What an approval writes, the decision and the idempotency row; approval itself is in {@link HeldReviewIT}. */
    @Test
    void afterADecisionTheStoredResultIsReplayed() throws Exception {
        Map<String, Object> change = copy(1, "k1", note("a", 0));
        ok(SENDER, change);
        jdbc.update("INSERT INTO sync.idempotency (device_id, idempotency_key, seq, change_type, payload_hash, "
            + "status, entity_id, event_at, entered_at, received_at, user_id) VALUES (?, 'k1', 1, 'test.note', "
            + "encode(sha256(convert_to(?, 'UTF8')), 'hex'), 'APPLIED', 'N-approved', now(), now(), now(), ?)",
            device, JSON.writeValueAsString(Map.of("id", "a")), AUTHOR);
        jdbc.update("UPDATE sync.held_change SET status = 'APPROVED', settled_by = 'u-admin', settled_at = now(), "
            + "entity_id = 'N-approved', sealed_copy = NULL WHERE device_id = ?", device);

        JsonNode sender = ok(SENDER, change);
        JsonNode author = ok(AUTHOR, readable(1, "k1", AUTHOR, note("a", 0)));

        assertThat(answers(sender)).containsExactly("APPLIED");
        assertThat(sender.get("results").get(0).get("entityId").isNull()).isTrue();
        assertThat(answers(author)).containsExactly("APPLIED");
        assertThat(author.get("results").get(0).get("entityId").asString()).isEqualTo("N-approved");
        assertThat(SyncTestHandlers.APPLIED).isEmpty();
    }

    @Test
    void anAuthorWhoCannotReadTheirOwnEntryHasItHeld() throws Exception {
        assertThat(answers(ok(AUTHOR, copy(1, "k1", note("a", 0))))).containsExactly("HELD");

        assertThat(held("k1")).containsEntry("author_id", AUTHOR).containsEntry("sender_id", AUTHOR);
        assertThat(SyncTestHandlers.APPLIED).isEmpty();
    }

    @Test
    void anAuthorsReadableChangeWithACopyIsSimplyApplied() throws Exception {
        Map<String, Object> change = readable(1, "k1", AUTHOR, note("a", 0));
        change.put("sealed", seal(1, "k1", AUTHOR, note("a", 0)));

        assertThat(answers(ok(AUTHOR, change))).containsExactly("APPLIED");
        assertThat(count("sync.held_change")).isZero();
    }

    @Test
    void aCopyThatCannotBeOpenedRecordsNothingAndStopsNobodyElse() throws Exception {
        SealedCopy good = seal(1, "k1", AUTHOR, note("a", 0));
        RecoveryKeys other = new RecoveryKeys(SealedCopies.newPrivateKey(), "", false);
        SealedCopy unknownKey = SealedCopies.seal(other.current().orElseThrow(),
            new SealedCopy.Binding(device, 1, "k1", AUTHOR), "{}".getBytes(UTF_8));
        SealedCopy anotherEntry = seal(2, "k1", AUTHOR, note("a", 0));
        SealedCopy badData = new SealedCopy(good.keyId(), good.wrappedKey(), good.iv(), "AAAA");
        Map<String, Object> noType = note("a", 0);
        noType.remove("type");
        Map<String, Object> noPrevious = note("a", 0);
        noPrevious.remove("previousSeq");
        Map<String, Object> noPayload = note("a", 0);
        noPayload.put("payload", null);

        SealedCopy empty = new SealedCopy(null, null, null, null);

        for (SealedCopy bad : new SealedCopy[] {unknownKey, anotherEntry, badData, empty,
                seal(1, "k1", AUTHOR, "not an object"), seal(1, "k1", AUTHOR, noType),
                seal(1, "k1", AUTHOR, noPrevious), seal(1, "k1", AUTHOR, noPayload),
                seal(1, "k1", AUTHOR, note("a", 1))}) {
            assertThat(answers(ok(SENDER, copy(1, "k1", AUTHOR, bad)))).containsExactly("NOT_PROCESSED:CANNOT_OPEN");
        }
        assertNothingRecorded();

        assertThat(answers(ok(SENDER, copy(1, "k1", AUTHOR, badData), copy(2, "k2", note("b", 1)),
            readable(3, "k3", SENDER, note("c", 0)))))
            .containsExactly("NOT_PROCESSED:CANNOT_OPEN", "NOT_PROCESSED:SEQUENCE_GAP", "APPLIED");
        assertThat(count("sync.held_change")).isZero();
    }

    /** A copy's key and author are stored as sent, so they are checked like a readable change's (AHMS-275). */
    @Test
    void aNulCharacterInACopysKeyOrAuthorRefusesTheBatch() throws Exception {
        String author = AUTHOR + "\u0000";

        assertThat(post(SENDER, copy(1, "k\u0000", note("a", 0))).statusCode()).isEqualTo(400);
        assertThat(post(SENDER, copy(1, "k1", author, seal(1, "k1", author, note("a", 0)))).statusCode())
            .isEqualTo(400);
        assertNothingRecorded();
    }

    @Test
    void aHeldPatientRegistrationKeepsItsTemporaryNumber() throws Exception {
        ok(SENDER, copy(1, "k1", entry("patient.register", Map.of("tempNumber", "TMP-" + device + "-0001"), 0)));

        assertThat(held("k1")).containsEntry("temp_number", "TMP-" + device + "-0001");
    }

    @Test
    void aChangeThatUsesAHeldRegistrationWaitsForIt() throws Exception {
        String temp = "TMP-" + device + "-0001";
        Map<String, Object> registration = entry("test.register", Map.of("tempNumber", temp), 0);
        ok(SENDER, copy(1, "k1", registration));
        Map<String, Object> visit = entry("test.note", Map.of("id", temp), 1);

        JsonNode withoutCopy = ok(AUTHOR, readable(2, "k2", AUTHOR, visit));

        assertThat(answers(withoutCopy)).containsExactly("NOT_PROCESSED:WAITS_FOR_HELD_CHANGE");
        assertThat(count("sync.held_change")).isEqualTo(1);
        assertThat(count("sync.idempotency")).isZero();

        Map<String, Object> withCopy = readable(2, "k2", AUTHOR, visit);
        withCopy.put("sealed", seal(2, "k2", AUTHOR, visit));
        assertThat(answers(ok(AUTHOR, withCopy))).containsExactly("HELD");
        assertThat(answers(ok(AUTHOR, withCopy))).containsExactly("HELD");
        assertThat(held("k2")).containsEntry("author_id", AUTHOR).containsEntry("sender_id", AUTHOR);
        assertThat(SyncTestHandlers.APPLIED).isEmpty();

        assertThat(answers(ok(AUTHOR, readable(1, "k1", AUTHOR, registration), readable(2, "k2", AUTHOR, visit))))
            .containsExactly("APPLIED", "APPLIED");
        assertThat(held("k2")).containsEntry("status", "BY_AUTHOR");
    }

    @Test
    void onlyATemporaryNumberOfThisComputerCanMakeAChangeWait() throws Exception {
        // A forged registration naming an ordinary value would otherwise hold back every change that has it.
        // Walk-in tokens and receipt numbers have the computer's name too, but are not patient numbers.
        for (String claimed : new String[] {"MALE", "TMP-OTHER-0001", "TMP-" + device + "-x", "TMP-" + device + "-01",
                "W-" + device + "-001", "W-" + device + "-0001", "RCP-" + device + "-0001"}) {
            long seq = SyncTestHandlers.APPLIED.size() + 1;
            String key = "forged-" + seq;
            ok(SENDER, copy(seq * 10, key, SENDER, seal(seq * 10, key, SENDER,
                entry("test.register", Map.of("tempNumber", claimed), seq == 1 ? 0 : (seq - 1) * 10))));

            assertThat(held(key)).containsEntry("temp_number", null);
            assertThat(answers(ok(AUTHOR,
                readable(seq, "k" + seq, AUTHOR, entry("test.note", Map.of("id", claimed), seq - 1)))))
                .containsExactly("APPLIED");
        }
    }

    @Test
    void onlyTheAuthorsOwnRefusedRegistrationEndsTheWaitForItsNumber() throws Exception {
        String temp = "TMP-" + device + "-0007";
        // Refused here for lack of permission: a settled refusal, so this number never gets a permanent one.
        Map<String, Object> registration = entry("patient.register", Map.of("tempNumber", temp), 0);
        ok(SENDER, copy(1, "forged", registration));
        assertThat(answers(ok(SENDER, readable(2, "theirs", SENDER, registration))))
            .containsExactly("REJECTED:FORBIDDEN");
        Map<String, Object> walkIn = entry("test.note", Map.of("id", temp), 1);

        assertThat(answers(ok(AUTHOR, readable(3, "k3", AUTHOR, walkIn))))
            .containsExactly("NOT_PROCESSED:WAITS_FOR_HELD_CHANGE");

        assertThat(answers(ok(AUTHOR,
            readable(3, "real", AUTHOR, entry("patient.register", Map.of("tempNumber", temp), 1)),
            readable(4, "k3", AUTHOR, entry("test.note", Map.of("id", temp), 3)))))
            .containsExactly("REJECTED:FORBIDDEN", "APPLIED");
    }

    @Test
    void whatWaitsStopsTheBatchSoThatNothingOvertakesIt() throws Exception {
        String temp = "TMP-" + device + "-0001";
        ok(SENDER, copy(1, "k1", entry("test.register", Map.of("tempNumber", temp), 0)));
        // A forged row on the waiting change's number would let the one after it pass.
        ok(SENDER, copy(2, "forged", note("x", 1)));
        Map<String, Object> visit = entry("test.note", Map.of("id", temp), 1);

        assertThat(answers(ok(AUTHOR, readable(2, "k2", AUTHOR, visit), readable(3, "k3", AUTHOR, note("c", 2)))))
            .containsExactly("NOT_PROCESSED:WAITS_FOR_HELD_CHANGE", "NOT_PROCESSED:EARLIER_CHANGE_STOPPED");

        // Its own copy is held beside the forged one, and still nothing overtakes it.
        Map<String, Object> withCopy = readable(2, "k2", AUTHOR, visit);
        withCopy.put("sealed", seal(2, "k2", AUTHOR, visit));
        assertThat(answers(ok(AUTHOR, withCopy, readable(3, "k3", AUTHOR, note("c", 2)))))
            .containsExactly("HELD", "NOT_PROCESSED:EARLIER_CHANGE_STOPPED");
        assertThat(count("sync.held_change")).isEqualTo(3);
        assertThat(SyncTestHandlers.APPLIED).isEmpty();
    }
}
