package com.zettab.ahms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * SC9 for Store 1 (AHMS-150): the Store 2 keeper is refused and each refusal audited, views by someone with view-only
 * store access are logged, the dashboard, and an issue from Store 1 end to end. Synthetic data only; the database is
 * shared, so each test uses its own user ids and items.
 */
class Store1ScopeIT extends PostgresIntegrationTest {

    private static final String STORE1 = "/api/v1/stores/store1";
    private static final String TRANSFERS = "/api/v1/stores/transfers";

    @Value("${local.server.port}")
    int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StockService stock;

    @Autowired
    private ObjectMapper json;

    private record Who(String user, String grants, String stores) {
    }

    private final Who counter = who("transfer.request:F,transfer.receive:L,inventory.receive:F", "");
    private final Who keeper1 = who("store1.view:F,store1.count:F,transfer.issue:F,transfer.receive:F", "S1:FULL");
    private final Who keeper2 = who("store2.view:F,store2.count:F,transfer.issue:F,transfer.receive:F", "S2:FULL");
    private final Who admin = who("store1.view:L,store1.count:L,transfer.receive:L", "S1:VIEW,S2:VIEW");

    private static Who who(String grants, String stores) {
        return new Who("s1it-" + UUID.randomUUID(), grants, stores);
    }

    @Test
    void theStore2KeeperIsRefusedOnStore1AndEachRefusalIsAudited() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "L1", StockTestData.FAR, "100");
        JsonNode transfer = requestTransfer(item, "10");
        String one = TRANSFERS + "/" + transfer.get("id").asLong();

        String[] stockPaths = {STORE1 + "/items", STORE1 + "/items?q=Test", STORE1 + "/items/" + item + "/lots",
            STORE1 + "/dashboard", STORE1 + "/counts"};
        for (String path : stockPaths) {
            assertThat(get(path, keeper2).statusCode()).as(path).isEqualTo(403);
        }
        // Holding the Store 1 key is not enough without the store.
        Who keyOnly = who("store1.view:F", "S2:FULL");
        assertThat(get(STORE1 + "/dashboard", keyOnly).statusCode()).isEqualTo(403);
        assertThat(refusals(keeper2)).isEqualTo(stockPaths.length);
        assertThat(refusals(keyOnly)).isEqualTo(1);

        // A transfer of the other store does not exist for them, and the try is still audited.
        assertThat(get(one, keeper2).statusCode()).isEqualTo(404);
        assertThat(post(one + "/issue", keeper2, issueBody(transfer, "10")).statusCode()).isEqualTo(404);
        assertThat(refusals(keeper2)).isEqualTo(stockPaths.length + 2);
        // Asking for the other store's transfers is refused, not answered with an empty list.
        assertThat(get(TRANSFERS + "?from=S1", keeper2).statusCode()).isEqualTo(403);
        assertThat(refusals(keeper2)).isEqualTo(stockPaths.length + 3);
        // The counter receives from Store 1 without holding the store, so it may still ask.
        assertThat(get(TRANSFERS + "?from=S1", counter).statusCode()).isEqualTo(200);

        // A transfer that really does not exist is not a refusal.
        assertThat(get(TRANSFERS + "/999999999", keeper2).statusCode()).isEqualTo(404);
        assertThat(refusals(keeper2)).isEqualTo(stockPaths.length + 3);
    }

    @Test
    void viewsWithViewOnlyAccessAreLoggedAndTheKeepersOwnAreNot() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "L1", StockTestData.FAR, "100");
        JsonNode transfer = requestTransfer(item, "10");
        String[] paths = {STORE1 + "/items", STORE1 + "/items/" + item + "/lots", STORE1 + "/dashboard",
            STORE1 + "/counts", TRANSFERS + "?from=S1", TRANSFERS + "/" + transfer.get("id").asLong()};

        for (String path : paths) {
            assertThat(get(path, keeper1).statusCode()).as(path).isEqualTo(200);
            assertThat(get(path, admin).statusCode()).as(path).isEqualTo(200);
        }

        assertThat(views(keeper1)).isZero();
        assertThat(views(admin)).isEqualTo(paths.length);
        assertThat(jdbc.queryForList("SELECT DISTINCT entity_id FROM audit.audit_event WHERE user_id = ? "
            + "AND action = 'STORE_VIEWED'", String.class, admin.user())).containsExactly("S1");
    }

    @Test
    void theDashboardCountsItemsLowStockExpiringBatchesAndRequests() throws Exception {
        JsonNode before = json.readTree(get(STORE1 + "/dashboard", keeper1).body());
        long item = StockTestData.item(jdbc);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Colombo"));
        receive(item, "S1", "SOON", today.plusDays(5), "40");
        receive(item, "S1", "GONE", today.minusDays(5), "7");
        jdbc.update("INSERT INTO pharmacy.item_reorder_level (item_id, location_code, reorder_level) "
            + "VALUES (?, 'S1', 50)", item);
        requestTransfer(item, "10");

        HttpResponse<String> response = get(STORE1 + "/dashboard", keeper1);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode after = json.readTree(response.body());
        assertThat(delta(before, after, "items")).isEqualTo(1);
        assertThat(delta(before, after, "belowReorder")).isEqualTo(1);
        assertThat(delta(before, after, "expiring")).isEqualTo(2);
        assertThat(delta(before, after, "requestsToIssue")).isEqualTo(1);
        assertThat(after.get("warningDays").asInt()).isEqualTo(90);
        // The lists hold everything their figure counts: the screen has nowhere else to show the rest.
        assertThat(after.get("expiringBatches").size()).isEqualTo(after.get("expiring").asInt());
        assertThat(after.get("lowStock").size()).isEqualTo(after.get("belowReorder").asInt());
        assertThat(after.get("requests").get(0).get("fromLocation").asString()).isEqualTo("S1");
        assertThat(response.body()).doesNotContain("cost");
        // Without the transfer permission there is nothing about requests.
        JsonNode viewer = json.readTree(get(STORE1 + "/dashboard", who("store1.view:F", "S1:FULL")).body());
        assertThat(viewer.get("requestsToIssue").isNull()).isTrue();
        assertThat(viewer.get("requests").size()).isZero();
    }

    @Test
    void aStore1RequestIsIssuedByItsKeeperAndReceivedAtTheCounter() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "E1", StockTestData.FAR, "100");
        JsonNode requested = requestTransfer(item, "60");
        String one = TRANSFERS + "/" + requested.get("id").asLong();

        HttpResponse<String> issued = post(one + "/issue", keeper1, issueBody(requested, "60"));
        assertThat(issued.statusCode()).as(issued.body()).isEqualTo(200);
        JsonNode sent = json.readTree(issued.body());
        JsonNode line = sent.get("lines").get(0);
        String receipt = "{\"lockVersion\":" + sent.get("lockVersion").asLong() + ",\"lots\":[{\"lineId\":"
            + line.get("lineId").asLong() + ",\"lotId\":" + line.get("lots").get(0).get("lotId").asLong()
            + ",\"qtyReceived\":60,\"qtyDamaged\":0,\"unitCode\":\"G\"}]}";

        assertThat(post(one + "/receive", counter, receipt).statusCode()).isEqualTo(200);

        assertThat(onHand(item, "S1")).isEqualByComparingTo("40");
        assertThat(onHand(item, "PH")).isEqualByComparingTo("60");
    }

    private static long delta(JsonNode before, JsonNode after, String field) {
        return after.get(field).asLong() - before.get(field).asLong();
    }

    private JsonNode requestTransfer(long item, String grams) throws Exception {
        HttpResponse<String> response = post(TRANSFERS, counter, "{\"requestKey\":\"" + StockTestData.code()
            + "\",\"fromLocation\":\"S1\",\"toLocation\":\"PH\",\"lines\":[{\"itemId\":" + item + ",\"qty\":" + grams
            + ",\"unitCode\":\"G\"}]}");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return json.readTree(response.body());
    }

    private static String issueBody(JsonNode transfer, String grams) {
        return "{\"lockVersion\":" + transfer.get("lockVersion").asLong() + ",\"lines\":[{\"lineId\":"
            + transfer.get("lines").get(0).get("lineId").asLong() + ",\"qty\":" + grams + ",\"unitCode\":\"G\"}]}";
    }

    private void receive(long item, String location, String lotNo, LocalDate expiry, String grams) {
        stock.post(StockTestData.posting(StockLine.intoLot(MovementType.RECEIPT,
            new NewLot(item, location, lotNo, expiry, LotState.AVAILABLE), new BigDecimal(grams), "G", null)));
    }

    private BigDecimal onHand(long item, String location) {
        return jdbc.queryForObject("SELECT coalesce(sum(b.on_hand), 0) FROM pharmacy.lot l "
            + "JOIN pharmacy.stock_balance b ON b.lot_id = l.id WHERE l.item_id = ? AND l.location_code = ?",
            BigDecimal.class, item, location);
    }

    private int refusals(Who who) {
        return audited(who, "ACCESS_REFUSED");
    }

    private int views(Who who) {
        return audited(who, "STORE_VIEWED");
    }

    private int audited(Who who, String action) {
        return jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE user_id = ? AND action = ?",
            Integer.class, who.user(), action);
    }

    private HttpResponse<String> get(String path, Who who) throws Exception {
        return send("GET", path, who, null);
    }

    private HttpResponse<String> post(String path, Who who, String body) throws Exception {
        return send("POST", path, who, body);
    }

    private HttpResponse<String> send(String method, String path, Who who, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .header("Content-Type", "application/json")
            .header("X-Test-User", who.user())
            .header("X-Test-Grants", who.grants())
            .header("X-Test-Stores", who.stores());
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
