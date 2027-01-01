package com.zettab.ahms.patient.duplicate;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-56: the review API for possible duplicates (duplicate.review), its audit trail and its limits. */
class DuplicateReviewIT extends PostgresIntegrationTest {

    private static final String REVIEWER = "duplicate.review:F";
    private static final String BASE = "/api/v1/patients/duplicates";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private HttpResponse<String> send(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("X-Test-User", "reviewer-1").header("X-Test-Grants", grants)
            .header("Content-Type", "application/json");
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(long flagId, String action, String body) throws Exception {
        return send("POST", BASE + "/" + flagId + "/" + action, REVIEWER, body);
    }

    private static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    private long[] pair() {
        DuplicateFixtures f = new DuplicateFixtures(jdbc);
        return new long[] {f.loner(), f.loner()};
    }

    private long flag() {
        long[] p = pair();
        return new DuplicateFixtures(jdbc).openFlag(p[0], p[1]);
    }

    private List<Map<String, Object>> audit(long flagId) {
        return jdbc.queryForList("SELECT user_id, action, details::text AS details FROM audit.audit_event "
            + "WHERE entity = 'duplicate_flag' AND entity_id = ? ORDER BY id", String.valueOf(flagId));
    }

    /** The two patient rows as text, to prove a decision did not touch them. */
    private String patientRows(long[] ids) {
        return jdbc.queryForObject("SELECT string_agg(p::text, '|' ORDER BY id) FROM patient.patient p "
            + "WHERE id IN (?, ?)", String.class, ids[0], ids[1]);
    }

    @Test
    void theOpenQueueListsFlagsWithBothPatientsPidAndName() throws Exception {
        long[] p = pair();
        long flag = new DuplicateFixtures(jdbc).openFlag(p[0], p[1]);

        HttpResponse<String> response = send("GET", BASE + "?size=100", REVIEWER, null);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode item = null;
        for (JsonNode candidate : json(response).get("items")) {
            if (candidate.get("id").asLong() == flag) {
                item = candidate;
            }
        }
        assertThat(item).as("flag %d in the open queue", flag).isNotNull();
        assertThat(item.get("status").asString()).isEqualTo("OPEN");
        assertThat(item.get("score").asInt()).isEqualTo(85);
        assertThat(item.get("patient").get("id").asLong()).isEqualTo(p[0]);
        assertThat(item.get("candidate").get("pid").asString())
            .isEqualTo(jdbc.queryForObject("SELECT pid FROM patient.patient WHERE id = ?", String.class, p[1]));
        assertThat(item.get("candidate").get("firstName").asString()).startsWith("Zq");
        assertThat(item.get("reasons").get(0).asString()).isEqualTo("SAME_NAME");
    }

    @Test
    void theStatusFilterAndPagingWork() throws Exception {
        long flag = flag();
        assertThat(post(flag, "not-duplicate", "{\"reason\":\"Different people\"}").statusCode()).isEqualTo(200);

        JsonNode open = json(send("GET", BASE + "?status=OPEN&size=100", REVIEWER, null));
        JsonNode decided = json(send("GET", BASE + "?status=NOT_DUPLICATE&size=100", REVIEWER, null));
        assertThat(ids(open)).doesNotContain(flag);
        assertThat(ids(decided)).contains(flag);

        JsonNode firstPage = json(send("GET", BASE + "?size=1&page=0", REVIEWER, null));
        assertThat(firstPage.get("items").size()).isEqualTo(1);
        assertThat(firstPage.get("size").asInt()).isEqualTo(1);
        assertThat(send("GET", BASE + "?status=MERGED", REVIEWER, null).statusCode()).isEqualTo(400);
        assertThat(send("GET", BASE + "?page=-1", REVIEWER, null).statusCode()).isEqualTo(400);
    }

    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.get("items").forEach(n -> ids.add(n.get("id").asLong()));
        return ids;
    }

    @Test
    void theCompareShowsBothRecordsSideBySide() throws Exception {
        DuplicateFixtures f = new DuplicateFixtures(jdbc);
        String nic = DuplicateFixtures.uniqueNic();
        String mobile = DuplicateFixtures.uniqueMobile();
        long a = f.patient("Anne", "Alpha", DuplicateFixtures.uniqueDob(), mobile, nic);
        long b = f.patient("Anna", "Alpha", DuplicateFixtures.uniqueDob(), null, null);
        long flag = f.openFlag(a, b);

        HttpResponse<String> response = send("GET", BASE + "/" + flag, REVIEWER, null);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json(response);
        JsonNode left = body.get("patient");
        assertThat(left.get("firstName").asString()).isEqualTo("Anne");
        assertThat(left.get("mobile").asString()).isEqualTo(mobile);
        assertThat(left.get("nic").asString()).isEqualTo(nic);
        assertThat(left.get("cityCode").asString()).isEqualTo("COLOMBO");
        assertThat(left.get("sexCode").asString()).isEqualTo("MALE");
        assertThat(left.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(left.get("dateOfBirth").asString()).matches("\\d{4}-\\d{2}-\\d{2}");
        assertThat(body.get("candidate").get("firstName").asString()).isEqualTo("Anna");
        assertThat(body.get("candidate").get("mobile").isNull()).isTrue();
        assertThat(body.get("reasons").size()).isEqualTo(2);
    }

    @Test
    void notDuplicateStoresTheTrimmedReasonAndIsAudited() throws Exception {
        long flag = flag();

        HttpResponse<String> response = post(flag, "not-duplicate", "{\"reason\":\"  Twins, different NICs  \"}");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.get("status").asString()).isEqualTo("NOT_DUPLICATE");
        assertThat(body.get("decisionReason").asString()).isEqualTo("Twins, different NICs");
        assertThat(body.get("decidedBy").asString()).isEqualTo("reviewer-1");
        assertThat(body.get("primaryPatientId").isNull()).isTrue();
        List<Map<String, Object>> rows = audit(flag);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("action")).isEqualTo("DUPLICATE_MARKED_NOT_DUPLICATE");
        assertThat(rows.get(0).get("user_id")).isEqualTo("reviewer-1");
        assertThat(rows.get(0).get("details").toString()).doesNotContain("Twins");
    }

    @Test
    void confirmLinksThePairNamesThePrimaryAndChangesNoPatientRow() throws Exception {
        long[] p = pair();
        long flag = new DuplicateFixtures(jdbc).openFlag(p[0], p[1]);
        String before = patientRows(p);

        HttpResponse<String> response = post(flag, "confirm", "{\"primaryPatientId\":" + p[1] + "}");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(body.get("primaryPatientId").asLong()).isEqualTo(p[1]);
        assertThat(patientRows(p)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.patient WHERE id IN (?, ?)", Integer.class,
            p[0], p[1])).isEqualTo(2);
        List<Map<String, Object>> rows = audit(flag);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("action")).isEqualTo("DUPLICATE_CONFIRMED");
        assertThat(rows.get(0).get("details").toString()).contains(String.valueOf(p[1]), String.valueOf(p[0]));
    }

    @Test
    void undoPutsADecidedFlagBackInTheQueueAndIsAudited() throws Exception {
        long[] p = pair();
        long flag = new DuplicateFixtures(jdbc).openFlag(p[0], p[1]);
        post(flag, "confirm", "{\"primaryPatientId\":" + p[0] + "}");

        HttpResponse<String> response = post(flag, "undo", null);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.get("status").asString()).isEqualTo("OPEN");
        assertThat(body.get("primaryPatientId").isNull()).isTrue();
        assertThat(body.get("decidedBy").isNull()).isTrue();
        assertThat(body.get("decisionReason").isNull()).isTrue();
        List<Map<String, Object>> rows = audit(flag);
        assertThat(rows).extracting(r -> r.get("action")).containsExactly("DUPLICATE_CONFIRMED",
            "DUPLICATE_DECISION_UNDONE");
        assertThat(rows.get(1).get("details").toString()).contains("CONFIRMED");
        // and it can be decided again
        assertThat(post(flag, "not-duplicate", "{\"reason\":\"On second thought, different\"}").statusCode())
            .isEqualTo(200);
    }

    @Test
    void everyRouteNeedsDuplicateReview() throws Exception {
        long[] p = pair();
        long flag = new DuplicateFixtures(jdbc).openFlag(p[0], p[1]);
        String other = "patient.view:F";

        assertThat(send("GET", BASE, other, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", BASE + "/" + flag, other, null).statusCode()).isEqualTo(403);
        assertThat(send("POST", BASE + "/" + flag + "/not-duplicate", other, "{\"reason\":\"Different people\"}")
            .statusCode()).isEqualTo(403);
        assertThat(send("POST", BASE + "/" + flag + "/confirm", other, "{\"primaryPatientId\":" + p[0] + "}")
            .statusCode()).isEqualTo(403);
        assertThat(send("POST", BASE + "/" + flag + "/undo", other, null).statusCode()).isEqualTo(403);

        assertThat(jdbc.queryForObject("SELECT status FROM patient.duplicate_flag WHERE id = ?", String.class, flag))
            .isEqualTo("OPEN");
        assertThat(audit(flag)).isEmpty();
    }

    @Test
    void aFlagThatIsNotOpenCannotBeDecidedAgainAndAnOpenOneCannotBeUndone() throws Exception {
        long[] p = pair();
        long flag = new DuplicateFixtures(jdbc).openFlag(p[0], p[1]);

        assertThat(post(flag, "undo", null).statusCode()).isEqualTo(409);
        assertThat(post(flag, "not-duplicate", "{\"reason\":\"Different people\"}").statusCode()).isEqualTo(200);
        assertThat(post(flag, "not-duplicate", "{\"reason\":\"Different people\"}").statusCode()).isEqualTo(409);
        assertThat(post(flag, "confirm", "{\"primaryPatientId\":" + p[0] + "}").statusCode()).isEqualTo(409);

        assertThat(audit(flag)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status FROM patient.duplicate_flag WHERE id = ?", String.class, flag))
            .isEqualTo("NOT_DUPLICATE");
    }

    @Test
    void twoReviewersDecidingTogetherGetOneSuccessAndOneConflict() throws Exception {
        long[] p = pair();
        long flag = new DuplicateFixtures(jdbc).openFlag(p[0], p[1]);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            Callable<Integer> notDuplicate = () -> {
                go.await();
                return post(flag, "not-duplicate", "{\"reason\":\"Different people\"}").statusCode();
            };
            Callable<Integer> confirm = () -> {
                go.await();
                return post(flag, "confirm", "{\"primaryPatientId\":" + p[0] + "}").statusCode();
            };
            Future<Integer> first = pool.submit(notDuplicate);
            Future<Integer> second = pool.submit(confirm);
            go.countDown();

            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
            assertThat(audit(flag)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void badInputIsRefusedWithNoChangeAndNoAudit() throws Exception {
        long[] p = pair();
        long flag = new DuplicateFixtures(jdbc).openFlag(p[0], p[1]);
        long outsider = new DuplicateFixtures(jdbc).loner();

        assertThat(post(flag, "not-duplicate", "{\"reason\":\"abc\"}").statusCode()).isEqualTo(400);
        assertThat(post(flag, "not-duplicate", "{\"reason\":\"   abc   \"}").statusCode()).isEqualTo(400);
        assertThat(post(flag, "not-duplicate", "{\"reason\":\"   \"}").statusCode()).isEqualTo(400);
        assertThat(post(flag, "not-duplicate", "{}").statusCode()).isEqualTo(400);
        assertThat(post(flag, "not-duplicate", "{\"reason\":\"" + "x".repeat(501) + "\"}").statusCode()).isEqualTo(400);
        assertThat(post(flag, "confirm", "{\"primaryPatientId\":" + outsider + "}").statusCode()).isEqualTo(400);
        assertThat(post(flag, "confirm", "{}").statusCode()).isEqualTo(400);

        assertThat(jdbc.queryForObject("SELECT status FROM patient.duplicate_flag WHERE id = ?", String.class, flag))
            .isEqualTo("OPEN");
        assertThat(audit(flag)).isEmpty();
        // the limits themselves are allowed
        assertThat(post(flag, "not-duplicate", "{\"reason\":\"abcd\"}").statusCode()).isEqualTo(200);
        post(flag, "undo", null);
        assertThat(post(flag, "not-duplicate", "{\"reason\":\"" + "x".repeat(500) + "\"}").statusCode()).isEqualTo(200);
    }

    @Test
    void anUnknownFlagIs404OnEveryRoute() throws Exception {
        long missing = jdbc.queryForObject("SELECT coalesce(max(id), 0) + 1000000 FROM patient.duplicate_flag",
            Long.class);

        assertThat(send("GET", BASE + "/" + missing, REVIEWER, null).statusCode()).isEqualTo(404);
        assertThat(post(missing, "not-duplicate", "{\"reason\":\"Different people\"}").statusCode()).isEqualTo(404);
        assertThat(post(missing, "confirm", "{\"primaryPatientId\":1}").statusCode()).isEqualTo(404);
        assertThat(post(missing, "undo", null).statusCode()).isEqualTo(404);
    }

    private int views(long patientId) {
        return jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'PATIENT_RECORD_VIEWED' "
            + "AND entity = 'patient' AND entity_id = ? AND details ->> 'view' = 'duplicate-review'", Integer.class,
            String.valueOf(patientId));
    }

    @Test
    void readingAFlagRecordsThatBothPatientsWereSeen() throws Exception {
        long[] ids = pair();
        long flag = new DuplicateFixtures(jdbc).openFlag(ids[0], ids[1]);

        assertThat(send("GET", "/api/v1/patients/duplicates/" + flag, REVIEWER, null).statusCode()).isEqualTo(200);
        assertThat(views(ids[0])).isEqualTo(1);
        assertThat(views(ids[1])).isEqualTo(1);

        assertThat(send("GET", "/api/v1/patients/duplicates?size=100", REVIEWER, null).statusCode()).isEqualTo(200);
        assertThat(views(ids[0])).isEqualTo(2);
    }
}
