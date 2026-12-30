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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * AHMS-273: an administrator reviews held entries. The author is a real reception user, so approval reads their rights
 * from the database. Data is synthetic.
 */
class HeldReviewIT extends PostgresIntegrationTest {

    private static final String ADMIN = "u-admin";
    private static final String REVIEW = "conflict.resolve:F";
    private static final String SENDER = "u-sender";
    private static final String EVENT_AT = "2026-12-18T08:00:00Z";
    private static final String ENTERED_AT = "2026-12-18T08:05:00Z";
    private static final String SECRET = "Zsynthetic-secret-name";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static final List<ChangeContext> APPLIED = new CopyOnWriteArrayList<>();
    static final List<PostUploadCheck.AppliedChange> CHECKED = new CopyOnWriteArrayList<>();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DeviceService devices;

    @Autowired
    RecoveryKeys recoveryKeys;

    String author;
    String device;
    String credential;

    @BeforeEach
    void setUp() {
        author = user("RECEPTION");
        device = "V" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        credential = devices.register(device, "Reception", false, "review-it").credential();
        APPLIED.clear();
        CHECKED.clear();
    }

    /* Reading */

    @Test
    void theListShowsOpenRowsWithoutContentAndTiesTogetherRowsThatShareANumberOrKey() throws Exception {
        hold(1, "k1", note(SECRET, 0));
        hold(1, "k1", note("forged", 0));
        hold(1, "k2", note("same-number", 0));
        hold(2, "k1", note("same-key", 1));
        hold(3, "k3", note("alone", 1));

        HttpResponse<String> response = get("/api/v1/sync/held?size=100", ADMIN, REVIEW);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).doesNotContain(SECRET).doesNotContain("payload").doesNotContain("sealed");
        List<JsonNode> rows = mine(JSON.readTree(response.body()));
        assertThat(rows).hasSize(5);
        JsonNode first = rows.get(0);
        assertThat(first.get("deviceId").asString()).isEqualTo(device);
        assertThat(first.get("seq").asLong()).isEqualTo(1);
        assertThat(first.get("authorId").asString()).isEqualTo(author);
        assertThat(first.get("authorName").asString()).isEqualTo("Review test");
        assertThat(first.get("senderId").asString()).isEqualTo(SENDER);
        assertThat(first.get("changeType").asString()).isEqualTo("review.note");
        assertThat(first.get("eventAt").asString()).isEqualTo(EVENT_AT);
        assertThat(first.get("enteredAt").asString()).isEqualTo(ENTERED_AT);
        assertThat(first.get("receivedAt").isNull()).isFalse();
        assertThat(first.get("alreadySettled").asBoolean()).isFalse();
        assertThat(first.get("mayDecide").asBoolean()).isTrue();
        List<Long> ids = rows.stream().map(r -> r.get("id").asLong()).toList();
        assertThat(related(first)).containsExactlyInAnyOrder(ids.get(1), ids.get(2), ids.get(3));
        assertThat(related(rows.get(4))).isEmpty();
    }

    @Test
    void onlyAFullGrantSeesAndDecides() throws Exception {
        hold(1, "k1", note(SECRET, 0));
        long id = id("k1");
        for (String path : new String[] {"/api/v1/sync/held", "/api/v1/sync/held/" + id}) {
            assertThat(get(path, null, null).statusCode()).isEqualTo(401);
            assertThat(get(path, ADMIN, "patient.view:F").statusCode()).isEqualTo(403);
            assertThat(get(path, ADMIN, "conflict.resolve:L").statusCode()).isEqualTo(403);
        }
        for (String path : new String[] {"/approve", "/refuse"}) {
            assertThat(post(id + path, ADMIN, "conflict.resolve:L").statusCode()).isEqualTo(403);
            assertThat(post(id + path, ADMIN, "patient.view:F").statusCode()).isEqualTo(403);
        }
        assertThat(status("k1")).isEqualTo("OPEN");
    }

    @Test
    void theSenderAndTheAuthorMayNeitherOpenNorDecideTheirEntry() throws Exception {
        hold(1, "k1", note(SECRET, 0));
        long id = id("k1");
        for (String involved : new String[] {SENDER, author}) {
            HttpResponse<String> opened = get("/api/v1/sync/held/" + id, involved, REVIEW);
            assertThat(opened.statusCode()).isEqualTo(403);
            assertThat(opened.body()).doesNotContain(SECRET);
            assertThat(post(id + "/approve", involved, REVIEW).statusCode()).isEqualTo(403);
            assertThat(post(id + "/refuse", involved, REVIEW).statusCode()).isEqualTo(403);
        }
        assertThat(status("k1")).isEqualTo("OPEN");
        assertThat(APPLIED).isEmpty();
        assertThat(audits("SYNC_HELD_VIEWED", id)).isEmpty();
    }

    @Test
    void openingAnEntryShowsItAndIsAudited() throws Exception {
        hold(1, "k1", note(SECRET, 0));
        long id = id("k1");

        HttpResponse<String> response = get("/api/v1/sync/held/" + id, ADMIN, REVIEW);
        get("/api/v1/sync/held/" + id, ADMIN, REVIEW);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("entry").get("changeType").asString()).isEqualTo("review.note");
        assertThat(body.get("payload").get("id").asString()).isEqualTo(SECRET);
        assertThat(body.get("cannotOpen").asBoolean()).isFalse();
        assertThat(audits("SYNC_HELD_VIEWED", id)).hasSize(2).allSatisfy(a -> {
            assertThat(a).containsEntry("user_id", ADMIN);
            assertThat((String) a.get("details")).contains(author).doesNotContain(SECRET);
        });
        assertThat(get("/api/v1/sync/held/999999999", ADMIN, REVIEW).statusCode()).isEqualTo(404);
        assertThat(post("999999999/approve", ADMIN, REVIEW).statusCode()).isEqualTo(404);
    }

    /* Approving */

    @Test
    void approvalRecordsTheAuthorAsCreatorEvenWhenTheyAreDisabledSince() throws Exception {
        String temp = temp(1);
        hold(1, "k1", registration(temp, 0));
        jdbc.update("UPDATE core.app_user SET status = 'DISABLED' WHERE id = ?", Long.parseLong(author));

        JsonNode decision = approve("k1");

        assertThat(decision.get("status").asString()).as(decision.toString()).isEqualTo("APPROVED");
        assertThat(decision.get("code").isNull()).isTrue();
        String pid = decision.get("entityId").asString();
        String patientId = String.valueOf(
            jdbc.queryForObject("SELECT id FROM patient.patient WHERE pid = ?", Long.class, pid));
        assertThat(jdbc.queryForObject("SELECT mapped_by FROM sync.temp_number_map WHERE device_id = ? "
            + "AND temp_number = ?", String.class, device, temp)).isEqualTo(author);
        assertThat(jdbc.queryForMap("SELECT user_id, ip_address FROM audit.audit_event "
            + "WHERE action = 'PATIENT_REGISTERED' AND entity_id = ?", patientId))
            .containsEntry("user_id", author).containsEntry("ip_address", null);
        assertThat(jdbc.queryForMap("SELECT status, settled_by, entity_id, sealed_copy::text AS sealed "
            + "FROM sync.held_change WHERE device_id = ?", device))
            .containsEntry("status", "APPROVED").containsEntry("settled_by", ADMIN)
            .containsEntry("entity_id", pid).containsEntry("sealed", null);
        assertThat(jdbc.queryForMap("SELECT user_id, status, seq, entity_id FROM sync.idempotency "
            + "WHERE device_id = ?", device))
            .containsEntry("user_id", author).containsEntry("status", "APPLIED").containsEntry("seq", 1L)
            .containsEntry("entity_id", pid);
        assertThat(cursor()).isEqualTo(1);
        Map<String, Object> applied = jdbc.queryForMap("SELECT user_id, ip_address, details::text AS details "
            + "FROM audit.audit_event WHERE device_id = ? AND action = 'SYNC_CHANGE_APPLIED'", device);
        assertThat(applied).containsEntry("user_id", author).containsEntry("ip_address", null);
        assertThat((String) applied.get("details")).contains("\"sentBy\":\"" + SENDER + "\"")
            .contains("\"approvedBy\":\"" + ADMIN + "\"").doesNotContain(SECRET);
        assertThat(audits("SYNC_HELD_APPROVED", jdbc.queryForObject(
            "SELECT id FROM sync.held_change WHERE device_id = ?", Long.class, device)))
            .singleElement().satisfies(a -> {
                assertThat(a).containsEntry("user_id", ADMIN);
                assertThat((String) a.get("details")).contains(author).contains(SENDER).doesNotContain(SECRET);
            });
    }

    @Test
    void theApproversRightsAreNeverLentAndARefusalLeavesTheRowOpen() throws Exception {
        String noRights = user(null);
        hold(1, "k1", entry("review.note", Map.of("id", "a"), 0), noRights);
        hold(2, "k2", entry("review.reject", Map.of("id", "a"), 0));
        hold(3, "k3", entry("review.invalid", Map.of("id", "a"), 0));
        Map<String, Object> early = note("a", 0);
        early.put("eventAt", "1990-01-01T00:00:00Z");
        hold(4, "k4", early);
        hold(5, "k5", entry("nobody.handles", Map.of("id", "a"), 0));
        hold(6, "k6", note("a", 0), "u-gone");

        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("k1", "FORBIDDEN");
        expected.put("k2", "RULE_BROKEN");
        expected.put("k3", "VALIDATION_FAILED");
        expected.put("k4", "INVALID_TIME");
        expected.put("k5", "UNKNOWN_CHANGE_TYPE");
        expected.put("k6", "AUTHOR_UNKNOWN");
        for (Map.Entry<String, String> e : expected.entrySet()) {
            JsonNode decision = decide(e.getKey(), "/approve", ADMIN, REVIEW + ",patient.create:F");
            assertThat(decision.get("status").asString()).as(e.getKey()).isEqualTo("OPEN");
            assertThat(decision.get("code").asString()).isEqualTo(e.getValue());
            assertThat(status(e.getKey())).isEqualTo("OPEN");
        }
        assertThat(count("sync.idempotency")).isZero();
        assertThat(APPLIED).isEmpty();
    }

    @Test
    void aClashGoesToTheClashReview() throws Exception {
        hold(1, "k1", entry("review.clash", Map.of("id", "a"), 0));

        JsonNode decision = approve("k1");

        assertThat(decision.get("status").asString()).isEqualTo("APPROVED");
        assertThat(decision.get("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(jdbc.queryForObject("SELECT user_id FROM sync.conflict WHERE device_id = ?", String.class, device))
            .isEqualTo(author);
        assertThat(jdbc.queryForMap("SELECT status, result_code, user_id FROM sync.idempotency WHERE device_id = ?",
            device)).containsEntry("status", "REJECTED").containsEntry("result_code", "VERSION_CONFLICT")
            .containsEntry("user_id", author);
        assertThat(CHECKED).isEmpty();
    }

    @Test
    void thePostUploadChecksRunAsForAnUpload() throws Exception {
        hold(1, "k1", note("a", 0));

        approve("k1");

        assertThat(CHECKED).containsExactly(
            new PostUploadCheck.AppliedChange(device, "review.note", "N-a", author));
        assertThat(APPLIED).singleElement().satisfies(c -> {
            assertThat(c.principal().userId()).isEqualTo(author);
            assertThat(c.ipAddress()).isNull();
        });
    }

    @Test
    void twoApprovalsAtOnceApplyOnce() throws Exception {
        hold(1, "k1", note("a", 0));
        long id = id("k1");

        List<CompletableFuture<HttpResponse<String>>> both = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            both.add(HttpClient.newHttpClient().sendAsync(postRequest(id + "/approve", ADMIN, REVIEW),
                HttpResponse.BodyHandlers.ofString()));
        }

        assertThat(both.stream().map(f -> f.join().statusCode()).toList()).containsExactlyInAnyOrder(200, 409);
        assertThat(APPLIED).hasSize(1);
        assertThat(get("/api/v1/sync/held/" + id, ADMIN, REVIEW).statusCode()).isEqualTo(409);
        assertThat(post(id + "/refuse", ADMIN, REVIEW).statusCode()).isEqualTo(409);
    }

    @Test
    void aNumberOrKeySettledByAnotherEntryIsAnsweredAndTheRowCanOnlyBeRefused() throws Exception {
        hold(1, "other", note("a", 0));
        ok(author, readable(1, "k1", author, note("c", 0)));

        assertThat(approve("other").get("code").asString()).isEqualTo("SEQUENCE_ALREADY_USED");
        // Another user's upload settles a key without touching the author's row under it.
        hold(3, "forged", note("x", 1));
        ok("u-other", readable(4, "forged", "u-other", note("y", 0)));
        assertThat(approve("forged").get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(status("other")).isEqualTo("OPEN");
        JsonNode list = JSON.readTree(get("/api/v1/sync/held?size=100", ADMIN, REVIEW).body());
        assertThat(mine(list)).allSatisfy(r -> assertThat(r.get("alreadySettled").asBoolean()).isTrue());

        assertThat(decide("other", "/refuse", ADMIN, REVIEW).get("status").asString()).isEqualTo("REFUSED");
    }

    @Test
    void approvingOutOfOrderDoesNotRefuseTheAuthorsEarlierUnsentEntries() throws Exception {
        hold(1, "k1", note("a", 0));
        hold(2, "k2", note("b", 1));
        hold(3, "k3", note("c", 2));
        approve("k3");

        assertThat(answers(ok(author, readable(1, "k1", author, note("a", 0)),
            readable(2, "k2", author, note("b", 1)), readable(3, "k3", author, note("c", 2)),
            readable(4, "k4", author, note("d", 3))))).containsExactly("APPLIED", "APPLIED", "APPLIED", "APPLIED");
        assertThat(cursor()).isEqualTo(4);
        assertThat(APPLIED).hasSize(4);
    }

    @Test
    void theAuthorsSeriesContinuesAfterAnApprovedEntry() throws Exception {
        hold(1, "k1", note("a", 0));
        approve("k1");

        assertThat(answers(ok(author, readable(2, "k2", author, note("b", 1))))).containsExactly("APPLIED");
    }

    @Test
    void anApprovedForgedRowWithAHighNumberDoesNotBlockItsSupposedAuthor() throws Exception {
        hold(1_000_000, "forged", note("x", 0));
        approve("forged");

        assertThat(answers(ok(author, readable(1, "k1", author, note("a", 0)),
            readable(2, "k2", author, note("b", 1))))).containsExactly("APPLIED", "APPLIED");
    }

    @Test
    void aDependentCannotBeApprovedBeforeItsRegistration() throws Exception {
        String temp = temp(1);
        hold(1, "k1", registration(temp, 0));
        hold(2, "k2", note(temp, 1));

        JsonNode early = approve("k2");

        assertThat(early.get("status").asString()).isEqualTo("OPEN");
        assertThat(early.get("code").asString()).isEqualTo("WAITS_FOR_EARLIER");
        String pid = approve("k1").get("entityId").asString();
        assertThat(approve("k2").get("status").asString()).isEqualTo("APPROVED");
        assertThat(APPLIED).singleElement()
            .satisfies(c -> assertThat(c.payload().get("id").asString()).isEqualTo(pid));
    }

    @Test
    void aRepeatOfAnApprovedEntryGetsTheStoredResultAndOnlyTheAuthorTheRecord() throws Exception {
        Map<String, Object> copy = hold(1, "k1", note("a", 0));
        approve("k1");

        JsonNode sender = ok(SENDER, copy);
        JsonNode own = ok(author, readable(1, "k1", author, note("a", 0)));

        assertThat(answers(sender)).containsExactly("APPLIED");
        assertThat(sender.get("results").get(0).get("entityId").isNull()).isTrue();
        assertThat(answers(own)).containsExactly("APPLIED");
        assertThat(own.get("results").get(0).get("entityId").asString()).isEqualTo("N-a");
        assertThat(APPLIED).hasSize(1);
    }

    @Test
    void anotherSpellingOfAnAccountNumberIsNobodysSoNobodyApprovesTheirOwnByIt() throws Exception {
        String reception = user("RECEPTION");
        hold(1, "k1", note("a", 0), "0" + reception);

        JsonNode decision = decide("k1", "/approve", reception, REVIEW);

        assertThat(decision.get("status").asString()).isEqualTo("OPEN");
        assertThat(decision.get("code").asString()).isEqualTo("AUTHOR_UNKNOWN");
        assertThat(APPLIED).isEmpty();
    }

    @Test
    void anApprovedForgedRowNeverAnswersForTheRealEntry() throws Exception {
        Map<String, Object> genuine = hold(1, "k1", note("real", 0));
        hold(1, "k1", note("forged", 0));
        approve("k1");

        assertThat(answers(ok(author, readable(1, "k1", author, note("real", 0)))))
            .containsExactly("REJECTED:IDEMPOTENCY_KEY_REUSED");
        assertThat(answers(ok(SENDER, genuine))).containsExactly("HELD");
        decide("k1", "/refuse", ADMIN, REVIEW);
        assertThat(answers(ok(SENDER, genuine))).containsExactly("REJECTED:REFUSED_BY_REVIEW");
        assertThat(APPLIED).hasSize(1);
    }

    /* Refusing */

    @Test
    void refusingKeepsTheCopyAndEveryLaterResendGetsTheSameAnswer() throws Exception {
        Map<String, Object> copy = hold(1, "k1", note(SECRET, 0));
        long id = id("k1");

        JsonNode decision = decide("k1", "/refuse", ADMIN, REVIEW);

        assertThat(decision.get("status").asString()).isEqualTo("REFUSED");
        assertThat(jdbc.queryForMap("SELECT status, settled_by, sealed_copy IS NOT NULL AS kept "
            + "FROM sync.held_change WHERE id = ?", id))
            .containsEntry("status", "REFUSED").containsEntry("settled_by", ADMIN).containsEntry("kept", true);
        assertThat(audits("SYNC_HELD_REFUSED", id)).singleElement()
            .satisfies(a -> assertThat((String) a.get("details")).contains(author).doesNotContain(SECRET));
        for (int i = 0; i < 2; i++) {
            assertThat(answers(ok(SENDER, copy))).containsExactly("REJECTED:REFUSED_BY_REVIEW");
            assertThat(answers(ok(author, readable(1, "k1", author, note(SECRET, 0)))))
                .containsExactly("REJECTED:REFUSED_BY_REVIEW");
        }
        assertThat(count("sync.idempotency")).isZero();
        assertThat(count("sync.held_change")).isEqualTo(1);
        assertThat(APPLIED).isEmpty();
    }

    @Test
    void theAuthorsSeriesContinuesPastARefusedEntry() throws Exception {
        hold(1, "k1", note("a", 0));
        decide("k1", "/refuse", ADMIN, REVIEW);

        assertThat(answers(ok(author, readable(1, "k1", author, note("a", 0)),
            readable(2, "k2", author, note("b", 1)))))
            .containsExactly("REJECTED:REFUSED_BY_REVIEW", "APPLIED");
        assertThat(answers(ok(author, readable(3, "k3", author, note("c", 2))))).containsExactly("APPLIED");
    }

    @Test
    void aRefusedForgedRowNeverKeepsTheRealEntryOut() throws Exception {
        hold(1, "k1", note("forged", 0));
        decide("k1", "/refuse", ADMIN, REVIEW);

        assertThat(answers(ok(author, readable(1, "k1", author, note("real", 0))))).containsExactly("APPLIED");
    }

    @Test
    void aRefusalDoesNotEndAnEntryOfWhichAnotherCopyStillWaits() throws Exception {
        hold(1, "k1", note("a", 0));
        long first = id("k1");
        hold(1, "k1", note("a", 0));
        assertThat(post(first + "/refuse", ADMIN, REVIEW).statusCode()).isEqualTo(200);

        assertThat(answers(ok(author, readable(1, "k1", author, note("a", 0))))).containsExactly("APPLIED");
    }

    @Test
    void otherContentHeldUnderARefusedEntrysNumberAndKeyDoesNotLiftTheRefusal() throws Exception {
        hold(1, "k1", note("a", 0));
        decide("k1", "/refuse", ADMIN, REVIEW);
        hold(1, "k1", note("unrelated", 0));

        assertThat(answers(ok(author, readable(1, "k1", author, note("a", 0)))))
            .containsExactly("REJECTED:REFUSED_BY_REVIEW");
        assertThat(APPLIED).isEmpty();
        assertThat(status("k1")).isEqualTo("OPEN");
    }

    @Test
    void theRefusedContentSealedAgainIsRefusedOnArrivalAndKeptNowhere() throws Exception {
        hold(1, "k1", note("a", 0));
        decide("k1", "/refuse", ADMIN, REVIEW);
        Map<String, Object> again = sealed(1, "k1", note("a", 0), author);

        assertThat(answers(ok(SENDER, again))).containsExactly("REJECTED:REFUSED_BY_REVIEW");
        assertThat(answers(ok(author, readable(1, "k1", author, note("a", 0)))))
            .containsExactly("REJECTED:REFUSED_BY_REVIEW");
        assertThat(count("sync.held_change")).isEqualTo(1);
        assertThat(APPLIED).isEmpty();
    }

    @Test
    void aCopySealedAfterARefusalNeverJoinsOneThatWasAlreadyWaiting() throws Exception {
        hold(1, "k1", note("a", 0));
        long first = id("k1");
        hold(1, "k1", note("a", 0));
        assertThat(post(first + "/refuse", ADMIN, REVIEW).statusCode()).isEqualTo(200);

        assertThat(answers(ok(SENDER, sealed(1, "k1", note("a", 0), author))))
            .containsExactly("REJECTED:REFUSED_BY_REVIEW");
        decide("k1", "/refuse", ADMIN, REVIEW);
        assertThat(answers(ok(author, readable(1, "k1", author, note("a", 0)))))
            .containsExactly("REJECTED:REFUSED_BY_REVIEW");
        assertThat(count("sync.held_change")).isEqualTo(2);
        assertThat(APPLIED).isEmpty();
    }

    @Test
    void theDependentsOfARefusedRegistrationStopWaiting() throws Exception {
        String temp = temp(1);
        hold(1, "k1", registration(temp, 0));
        decide("k1", "/refuse", ADMIN, REVIEW);

        assertThat(answers(ok(author, readable(2, "k2", author, note(temp, 1))))).containsExactly("APPLIED");
    }

    /* Helpers */

    private String user(String role) {
        long id = jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Review test') RETURNING id",
            Long.class, "review-" + UUID.randomUUID());
        if (role != null) {
            jdbc.update("INSERT INTO core.user_role (user_id, role_id) SELECT ?, id FROM core.role WHERE code = ?",
                id, role);
        }
        return String.valueOf(id);
    }

    private String temp(int n) {
        return "TMP-" + device + "-" + String.format("%04d", n);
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
        return entry("review.note", Map.of("id", id), previousSeq);
    }

    /** A quick registration, which needs no reference data beyond the seeded codes. */
    private static Map<String, Object> registration(String temp, long previousSeq) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("firstName", SECRET);
        body.put("sexCode", "MALE");
        body.put("ageYears", 30);
        body.put("mobile", "07" + String.format("%08d", Math.abs(temp.hashCode()) % 100_000_000));
        body.put("language", "EN");
        body.put("patientType", "NON_PAYING");
        body.put("privacyNotice", Map.of("signed", true, "signedBy", "PATIENT"));
        return entry("patient.register", Map.of("tempNumber", temp, "quick", true, "registration", body),
            previousSeq);
    }

    private Map<String, Object> hold(long seq, String key, Map<String, Object> entry) throws Exception {
        return hold(seq, key, entry, author);
    }

    /** Seals the entry and has the sender hand it over; returns what was sent. */
    private Map<String, Object> hold(long seq, String key, Map<String, Object> entry, String by) throws Exception {
        Map<String, Object> change = sealed(seq, key, entry, by);
        assertThat(answers(ok(SENDER, change))).containsExactly("HELD");
        return change;
    }

    /** The entry as a computer hands it over: sealed afresh, so each call gives another copy. */
    private Map<String, Object> sealed(long seq, String key, Map<String, Object> entry, String by) throws Exception {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("seq", seq);
        change.put("idempotencyKey", key);
        change.put("enteredBy", by);
        change.put("sealed", SealedCopies.seal(recoveryKeys.current().orElseThrow(),
            new SealedCopy.Binding(device, seq, key, by), JSON.writeValueAsString(entry).getBytes(UTF_8)));
        return change;
    }

    private static Map<String, Object> readable(long seq, String key, String by, Map<String, Object> entry) {
        Map<String, Object> change = new LinkedHashMap<>(entry);
        change.put("seq", seq);
        change.put("idempotencyKey", key);
        change.put("enteredBy", by);
        return change;
    }

    private JsonNode ok(String user, Object... changes) throws Exception {
        String body = JSON.writeValueAsString(Map.of("deviceId", device, "changes", List.of(changes)));
        HttpRequest request = HttpRequest.newBuilder(URI.create(url("/api/v1/sync/upload")))
            .header("Content-Type", "application/json").header("X-Device-Credential", credential)
            .header("X-Test-User", user).header("X-Test-Grants", "patient.create:F")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        HttpResponse<String> response =
            HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> answers(JsonNode response) {
        List<String> out = new ArrayList<>();
        response.get("results").forEach(r -> out.add(r.get("status").asString()
            + (r.get("code").isNull() ? "" : ":" + r.get("code").asString())));
        return out;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private HttpResponse<String> get(String path, String user, String grants) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url(path)));
        if (user != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest postRequest(String path, String user, String grants) {
        return HttpRequest.newBuilder(URI.create(url("/api/v1/sync/held/" + path)))
            .header("Content-Type", "application/json")
            .header("X-Test-User", user).header("X-Test-Grants", grants)
            .POST(HttpRequest.BodyPublishers.noBody()).build();
    }

    private HttpResponse<String> post(String path, String user, String grants) throws Exception {
        return HttpClient.newHttpClient().send(postRequest(path, user, grants), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode decide(String key, String action, String user, String grants) throws Exception {
        HttpResponse<String> response = post(id(key) + action, user, grants);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private JsonNode approve(String key) throws Exception {
        return decide(key, "/approve", ADMIN, REVIEW);
    }

    /** The newest open row under the key. */
    private long id(String key) {
        return jdbc.queryForObject("SELECT max(id) FROM sync.held_change WHERE device_id = ? "
            + "AND idempotency_key = ? AND status = 'OPEN'", Long.class, device, key);
    }

    private String status(String key) {
        return jdbc.queryForObject("SELECT status FROM sync.held_change WHERE device_id = ? AND idempotency_key = ? "
            + "ORDER BY id DESC LIMIT 1", String.class, device, key);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE device_id = ?", Integer.class, device);
    }

    private long cursor() {
        return jdbc.queryForObject("SELECT last_seq FROM sync.device_cursor WHERE device_id = ?", Long.class, device);
    }

    private List<Map<String, Object>> audits(String action, long id) {
        return jdbc.queryForList("SELECT user_id, details::text AS details FROM audit.audit_event "
            + "WHERE action = ? AND entity = 'sync_held_change' AND entity_id = ?", action, String.valueOf(id));
    }

    /** This test's computer among all open rows: other tests leave theirs behind. */
    private List<JsonNode> mine(JsonNode page) throws Exception {
        List<JsonNode> rows = new ArrayList<>();
        JsonNode current = page;
        for (int next = 1; ; next++) {
            current.get("items").forEach(r -> {
                if (r.get("deviceId").asString().equals(device)) {
                    rows.add(r);
                }
            });
            if (next >= current.get("totalPages").asInt()) {
                return rows;
            }
            current = JSON.readTree(get("/api/v1/sync/held?size=100&page=" + next, ADMIN, REVIEW).body());
        }
    }

    private static List<Long> related(JsonNode row) {
        List<Long> ids = new ArrayList<>();
        row.get("related").forEach(i -> ids.add(i.asLong()));
        return ids;
    }

    @TestConfiguration
    static class Handlers {

        @Bean
        SyncChangeHandler reviewNote() {
            return handler("review.note", context -> {
                APPLIED.add(context);
                return "N-" + context.payload().get("id").asString();
            });
        }

        @Bean
        SyncChangeHandler reviewReject() {
            return handler("review.reject", context -> {
                throw new ChangeRejectedException("RULE_BROKEN");
            });
        }

        @Bean
        SyncChangeHandler reviewInvalid() {
            return handler("review.invalid", context -> {
                throw new com.zettab.ahms.shared.error.InvalidInputException(
                    List.of(com.zettab.ahms.shared.error.FieldIssue.of("name", "NotBlank")));
            });
        }

        @Bean
        SyncChangeHandler reviewClash() {
            return handler("review.clash", context -> {
                throw new SyncConflictException(new ConflictDraft(ConflictKind.RECORD, "review_thing", "1", 1L, 2L,
                    Map.of("a", "1"), Map.of("a", "2")));
            });
        }

        @Bean
        PostUploadCheck reviewCheck() {
            return change -> {
                if (change.changeType().startsWith("review.")) {
                    CHECKED.add(change);
                }
            };
        }

        private static SyncChangeHandler handler(String type,
                java.util.function.Function<ChangeContext, String> body) {
            return new SyncChangeHandler() {
                @Override
                public String changeType() {
                    return type;
                }

                @Override
                public String requiredPermission() {
                    return "patient.create";
                }

                @Override
                public String apply(ChangeContext context) {
                    return body.apply(context);
                }
            };
        }
    }
}
