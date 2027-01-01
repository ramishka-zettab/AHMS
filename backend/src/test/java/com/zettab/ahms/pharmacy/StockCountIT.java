package com.zettab.ahms.pharmacy;

import static com.zettab.ahms.pharmacy.StockTestData.FAR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class StockCountIT extends PostgresIntegrationTest {

    private static final String PH = "/api/v1/pharmacy/counts";
    private static final String S1 = "/api/v1/stores/store1/counts";
    private static final String S2 = "/api/v1/stores/store2/counts";
    private static final String APPROVALS = "/api/v1/stock-counts";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Who PHARMACIST = new Who("7101", "inventory.adjust:F", "");
    private static final Who KEEPER1 = new Who("7102", "store1.count:F", "S1:FULL");
    private static final Who KEEPER2 = new Who("7103", "store2.count:F", "S2:FULL");
    private static final Who ADMIN = new Who("7104", "stock.count.approve:F,store1.count:L,store2.count:L",
        "S1:VIEW,S2:VIEW");

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StockService stock;

    private record Who(String user, String grants, String stores) {
    }

    /** A location has one unfinished count, so no test may leave one behind. */
    @AfterEach
    void closeCounts() {
        jdbc.update("UPDATE pharmacy.stock_count SET status = 'CANCELLED' "
            + "WHERE status IN ('OPEN', 'AWAITING_APPROVAL')");
    }

    @Test
    void aCountWithNoDifferenceIsPostedAndMovesNoStock() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = receive(item, "PH", "A", "100");
        JsonNode count = start(PH, PHARMACIST, false);
        assertThat(line(count, lot).get("qtyExpected").decimalValue()).isEqualByComparingTo("100");

        JsonNode saved = fill(PH, PHARMACIST, count, lot, "100", null);
        JsonNode done = ok(200, call("POST", PH + "/" + id(saved) + "/finish", PHARMACIST, version(saved)));

        assertThat(done.get("status").asString()).isEqualTo("POSTED");
        assertThat(adjustments(id(done))).isEmpty();
        assertThat(actions(id(done))).containsExactly("STOCK_COUNT_STARTED", "STOCK_COUNT_POSTED");
    }

    @Test
    void aDifferenceWithinTheRawMaterialToleranceIsPostedAtOnce() throws Exception {
        long item = rawMaterial();
        long lot = receive(item, "S2", "R", "5000");
        JsonNode count = start(S2, KEEPER2, false);
        JsonNode saved = fill(S2, KEEPER2, count, lot, "4.9", "EVAPORATION_DRYING", "KG");

        JsonNode done = ok(200, call("POST", S2 + "/" + id(saved) + "/finish", KEEPER2, version(saved)));

        assertThat(done.get("status").asString()).isEqualTo("POSTED");
        assertThat(onHand(lot)).isEqualByComparingTo("4900");
        assertThat(adjustments(id(done))).containsExactly("-100.000");
    }

    @Test
    void aDifferenceAboveToleranceWaitsForApproval() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = receive(item, "S1", "L", "100");
        JsonNode count = start(S1, KEEPER1, false);
        JsonNode saved = fill(S1, KEEPER1, count, lot, "99", "MISCOUNT");

        JsonNode waiting = ok(200, call("POST", S1 + "/" + id(saved) + "/finish", KEEPER1, version(saved)));

        assertThat(waiting.get("status").asString()).isEqualTo("AWAITING_APPROVAL");
        assertThat(onHand(lot)).isEqualByComparingTo("100");
        assertThat(ids(call("GET", APPROVALS + "?size=100", ADMIN, null))).contains(id(waiting));
        refused(403, call("POST", APPROVALS + "/" + id(waiting) + "/approve", KEEPER1, version(waiting)));

        JsonNode approved = ok(200, call("POST", APPROVALS + "/" + id(waiting) + "/approve", ADMIN,
            version(waiting)));

        assertThat(approved.get("status").asString()).isEqualTo("POSTED");
        assertThat(onHand(lot)).isEqualByComparingTo("99");
        assertThat(jdbc.queryForObject("SELECT approved_by FROM pharmacy.stock_count WHERE id = ?", String.class,
            id(approved))).isEqualTo("7104");
        assertThat(actions(id(approved))).containsExactly("STOCK_COUNT_STARTED", "STOCK_COUNT_SUBMITTED",
            "STOCK_COUNT_APPROVED");
    }

    @Test
    void aRejectedCountMovesNoStock() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = receive(item, "S1", "J", "10");
        JsonNode count = start(S1, KEEPER1, false);
        JsonNode saved = fill(S1, KEEPER1, count, lot, "12", "UNRECORDED_RECEIPT");
        JsonNode waiting = ok(200, call("POST", S1 + "/" + id(saved) + "/finish", KEEPER1, version(saved)));

        JsonNode rejected = ok(200, call("POST", APPROVALS + "/" + id(waiting) + "/reject", ADMIN,
            version(waiting)));

        assertThat(rejected.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(onHand(lot)).isEqualByComparingTo("10");
    }

    @Test
    void onlyASecondPersonWithAFullGrantDecidesAFinishedCount() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = receive(item, "S1", "W", "10");
        JsonNode count = start(S1, KEEPER1, false);
        JsonNode saved = fill(S1, KEEPER1, count, lot, "8", "DAMAGE");
        JsonNode waiting = ok(200, call("POST", S1 + "/" + id(saved) + "/finish", KEEPER1, version(saved)));
        String decide = APPROVALS + "/" + id(waiting);

        refused(409, call("POST", S1 + "/" + id(waiting) + "/cancel", KEEPER1, version(waiting)));
        Who counterAsApprover = new Who(KEEPER1.user(), "stock.count.approve:F", "S1:VIEW");
        refused(409, call("POST", decide + "/approve", counterAsApprover, version(waiting)));
        refused(409, call("POST", decide + "/reject", counterAsApprover, version(waiting)));
        Who limited = new Who("7106", "stock.count.approve:L", "S1:VIEW");
        refused(403, call("POST", decide + "/approve", limited, version(waiting)));
        assertThat(onHand(lot)).isEqualByComparingTo("10");

        stock.post(StockTestData.posting(StockTestData.take(MovementType.WRITE_OFF, lot, "-2")));
        assertThat(line(ok(200, call("GET", decide, ADMIN, null)), lot).get("recount").asBoolean()).isTrue();
    }

    @Test
    void whoeverEnteredAQuantityOrFinishedTheCountCannotDecideIt() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = receive(item, "S1", "Y", "10");
        Who enterer = new Who("7107", "store1.count:F", "S1:FULL");
        Who finisher = new Who("7108", "store1.count:F", "S1:FULL");
        JsonNode count = start(S1, KEEPER1, false);
        JsonNode saved = fill(S1, enterer, count, lot, "8", "DAMAGE");
        // Entered again by someone else: the first enterer still counted.
        saved = fill(S1, finisher, saved, lot, "8", "DAMAGE");
        JsonNode waiting = ok(200, call("POST", S1 + "/" + id(saved) + "/finish", finisher, version(saved)));
        String approve = APPROVALS + "/" + id(waiting) + "/approve";

        for (Who counter : List.of(KEEPER1, enterer, finisher)) {
            refused(409, call("POST", approve, new Who(counter.user(), "stock.count.approve:F", "S1:VIEW"),
                version(waiting)));
        }
        assertThat(onHand(lot)).isEqualByComparingTo("10");
        ok(200, call("POST", approve, ADMIN, version(waiting)));
    }

    @Test
    void aBlindCountStaysHiddenFromCountersUntilItIsPosted() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = receive(item, "S1", "X", "10");
        JsonNode count = start(S1, KEEPER1, true);
        JsonNode saved = fill(S1, KEEPER1, count, lot, "7", "MISCOUNT");
        JsonNode waiting = ok(200, call("POST", S1 + "/" + id(saved) + "/finish", KEEPER1, version(saved)));
        assertThat(line(waiting, lot).get("qtyExpected").isNull()).isTrue();
        assertThat(line(waiting, lot).get("difference").isNull()).isTrue();

        JsonNode reviewed = ok(200, call("GET", APPROVALS + "/" + id(waiting), ADMIN, null));
        assertThat(line(reviewed, lot).get("qtyExpected").decimalValue()).isEqualByComparingTo("10");

        ok(200, call("POST", APPROVALS + "/" + id(waiting) + "/reject", ADMIN, version(waiting)));
        JsonNode rejected = ok(200, call("GET", S1 + "/" + id(waiting), KEEPER1, null));
        assertThat(line(rejected, lot).get("qtyExpected").isNull()).isTrue();
    }

    @Test
    void everyLineIsCountedAndEveryDifferenceHasAReason() throws Exception {
        long item = StockTestData.item(jdbc);
        long first = receive(item, "PH", "F1", "10");
        long second = receive(item, "PH", "F2", "20");
        JsonNode count = start(PH, PHARMACIST, false);
        String finish = PH + "/" + id(count) + "/finish";

        JsonNode saved = fill(PH, PHARMACIST, count, first, "9", null, "G", second);
        refused(400, call("POST", finish, PHARMACIST, version(saved)));

        saved = fill(PH, PHARMACIST, saved, second, "20", null);
        HttpResponse<String> noReason = call("POST", finish, PHARMACIST, version(saved));
        refused(400, noReason);
        assertThat(noReason.body()).contains("reasonCode");

        refused(400, call("PUT", PH + "/" + id(saved) + "/lines", PHARMACIST,
            entry(saved, first, "9", "NO_SUCH_REASON", "G")));
        assertThat(onHand(first)).isEqualByComparingTo("10");
    }

    @Test
    void aLotThatMovedAfterItWasCountedMustBeCountedAgain() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = receive(item, "PH", "M", "100");
        JsonNode count = start(PH, PHARMACIST, false);
        JsonNode saved = fill(PH, PHARMACIST, count, lot, "100", null);
        stock.post(StockTestData.posting(StockTestData.take(MovementType.DISPENSE, lot, "-30")));

        refused(409, call("POST", PH + "/" + id(saved) + "/finish", PHARMACIST, version(saved)));

        saved = fill(PH, PHARMACIST, saved, lot, "70", null);
        JsonNode done = ok(200, call("POST", PH + "/" + id(saved) + "/finish", PHARMACIST, version(saved)));
        assertThat(done.get("status").asString()).isEqualTo("POSTED");
        assertThat(onHand(lot)).isEqualByComparingTo("70");
    }

    @Test
    void aBlindCountHidesTheExpectedQuantityUntilItIsFinished() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = receive(item, "PH", "B", "10");

        JsonNode count = start(PH, PHARMACIST, true);
        assertThat(line(count, lot).get("qtyExpected").isNull()).isTrue();
        JsonNode saved = fill(PH, PHARMACIST, count, lot, "10", null);
        assertThat(line(saved, lot).get("qtyExpected").isNull()).isTrue();

        JsonNode done = ok(200, call("POST", PH + "/" + id(saved) + "/finish", PHARMACIST, version(saved)));
        assertThat(line(done, lot).get("qtyExpected").decimalValue()).isEqualByComparingTo("10");
    }

    @Test
    void countsAreScopedToTheirStore() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "S", "10");

        refused(403, call("POST", S1, KEEPER2, "{\"blind\":false}"));
        refused(403, call("POST", S1, new Who("7105", "store1.count:F", "S2:FULL"), "{\"blind\":false}"));
        refused(403, call("POST", S1, ADMIN, "{\"blind\":false}"));
        refused(401, call("GET", S1, new Who(null, "", ""), null));

        JsonNode count = start(S1, KEEPER1, false);
        ok(200, call("GET", S1 + "/" + id(count), ADMIN, null));
        refused(404, call("GET", S2 + "/" + id(count), KEEPER2, null));
        refused(403, call("GET", APPROVALS + "/" + id(count), KEEPER1, null));
    }

    @Test
    void oneLocationHasOneUnfinishedCountAndStaleActionsAreRefused() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = receive(item, "PH", "O", "10");
        JsonNode count = start(PH, PHARMACIST, false);

        refused(409, call("POST", PH, PHARMACIST, "{\"blind\":false}"));
        fill(PH, PHARMACIST, count, lot, "10", null);
        refused(409, call("PUT", PH + "/" + id(count) + "/lines", PHARMACIST, entry(count, lot, "9", null, "G")));

        JsonNode current = ok(200, call("GET", PH + "/" + id(count), PHARMACIST, null));
        JsonNode cancelled = ok(200, call("POST", PH + "/" + id(count) + "/cancel", PHARMACIST, version(current)));
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        refused(409, call("POST", PH + "/" + id(count) + "/finish", PHARMACIST, version(cancelled)));
    }

    @Test
    void theDatabaseAllowsOneUnfinishedCountPerLocation() {
        String insert = "INSERT INTO pharmacy.stock_count (location_code, started_by) VALUES ('PH', 'x')";
        jdbc.update(insert);
        assertThatThrownBy(() -> jdbc.update(insert)).hasMessageContaining("stock_count_one_unfinished");
    }

    // --- helpers

    private long rawMaterial() {
        long item = StockTestData.item(jdbc);
        jdbc.update("INSERT INTO pharmacy.raw_material (item_id, kind_code) VALUES (?, 'BARK')", item);
        return item;
    }

    private long receive(long item, String location, String lotNo, String grams) {
        return stock.post(StockTestData.posting(StockLine.intoLot(MovementType.RECEIPT,
            new NewLot(item, location, lotNo, FAR, LotState.AVAILABLE), new BigDecimal(grams), "G", null)))
            .get(0).lotId();
    }

    private JsonNode start(String path, Who who, boolean blind) throws Exception {
        return ok(201, call("POST", path, who, "{\"blind\":" + blind + "}"));
    }

    private JsonNode fill(String path, Who who, JsonNode count, long lot, String qty, String reason)
            throws Exception {
        return fill(path, who, count, lot, qty, reason, "G");
    }

    /**
     * Counts the given lot, and every other uncounted line as the system has it: the database is shared, so the
     * sheet also holds lots other tests left. Lines of {@code leave} stay uncounted.
     */
    private JsonNode fill(String path, Who who, JsonNode count, long lot, String qty, String reason, String unit,
                          long... leave) throws Exception {
        List<String> lines = new ArrayList<>();
        lines.add(counted(line(count, lot).get("lineId").asLong(), qty, unit, reason));
        for (JsonNode other : count.get("lines")) {
            long otherLot = other.get("lotId").asLong();
            if (otherLot != lot && other.get("qtyCounted").isNull()
                    && Arrays.stream(leave).noneMatch(left -> left == otherLot)) {
                lines.add(counted(other.get("lineId").asLong(), onHand(otherLot).toPlainString(),
                    other.get("baseUnit").asString(), null));
            }
        }
        return ok(200, call("PUT", path + "/" + id(count) + "/lines", who, body(count, lines)));
    }

    private static String entry(JsonNode count, long lot, String qty, String reason, String unit) {
        return body(count, List.of(counted(line(count, lot).get("lineId").asLong(), qty, unit, reason)));
    }

    private static String counted(long lineId, String qty, String unit, String reason) {
        return "{\"lineId\":" + lineId + ",\"qtyCounted\":" + qty + ",\"unitCode\":\"" + unit + "\",\"reasonCode\":"
            + (reason == null ? "null" : "\"" + reason + "\"") + "}";
    }

    private static String body(JsonNode count, List<String> lines) {
        return "{\"lockVersion\":" + count.get("lockVersion").asLong() + ",\"lines\":["
            + String.join(",", lines) + "]}";
    }

    private static String version(JsonNode count) {
        return "{\"lockVersion\":" + count.get("lockVersion").asLong() + "}";
    }

    private static long id(JsonNode count) {
        return count.get("id").asLong();
    }

    private static JsonNode line(JsonNode count, long lot) {
        for (JsonNode line : count.get("lines")) {
            if (line.get("lotId").asLong() == lot) {
                return line;
            }
        }
        throw new AssertionError("lot " + lot + " is not on the sheet");
    }

    private BigDecimal onHand(long lot) {
        return jdbc.queryForObject("SELECT on_hand FROM pharmacy.stock_balance WHERE lot_id = ?", BigDecimal.class,
            lot);
    }

    private List<String> adjustments(long count) {
        return jdbc.queryForList("SELECT qty::text FROM pharmacy.stock_ledger WHERE ref_type = 'STOCK_COUNT' "
            + "AND ref_id = ? AND movement_type = 'COUNT_ADJUSTMENT' ORDER BY id", String.class,
            String.valueOf(count));
    }

    private List<String> actions(long count) {
        return jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'pharmacy.stock_count' "
            + "AND entity_id = ? ORDER BY id", String.class, String.valueOf(count));
    }

    private List<Long> ids(HttpResponse<String> response) {
        List<Long> ids = new ArrayList<>();
        ok(200, response).get("items").forEach(count -> ids.add(count.get("id").asLong()));
        return ids;
    }

    private static JsonNode ok(int status, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return JSON.readTree(response.body());
    }

    private static void refused(int status, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
    }

    private HttpResponse<String> call(String method, String path, Who who, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        if (who.user() != null) {
            request.header("X-Test-User", who.user()).header("X-Test-Grants", who.grants());
            if (!who.stores().isEmpty()) {
                request.header("X-Test-Stores", who.stores());
            }
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
