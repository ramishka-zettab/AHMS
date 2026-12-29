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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TransferIT extends PostgresIntegrationTest {

    private static final String BASE = "/api/v1/stores/transfers";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The counter: a pharmacist's grants, no store access. */
    private static final Who COUNTER = new Who("7001",
        "transfer.request:F,transfer.issue:L,transfer.receive:L,inventory.receive:F", "");
    private static final Who KEEPER1 = new Who("7002", "transfer.issue:F,transfer.receive:F", "S1:FULL");
    private static final Who KEEPER2 = new Who("7003", "transfer.issue:F,transfer.receive:F", "S2:FULL");

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StockService stock;

    private record Who(String user, String grants, String stores) {
    }

    @Test
    void aTransferGoesFromRequestToReceiptAndTheStockBalances() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "B-late", FAR, "1000", "3");
        receive(item, "S1", "A-early", FAR.minusYears(1), "400", "3");

        JsonNode requested = ok(201, call("POST", "", COUNTER, request("S1", item, "1", "KG")));
        assertThat(requested.get("status").asString()).isEqualTo("REQUESTED");
        assertThat(requested.get("transferNo").asString()).matches("TR-\\d{4}-\\d{6}");
        assertThat(number(requested.get("lines").get(0), "qtyRequested")).isEqualByComparingTo("1000");

        JsonNode issued = ok(200, call("POST", id(requested) + "/issue", KEEPER1, issue(requested, "1", "KG")));
        assertThat(issued.get("status").asString()).isEqualTo("ISSUED");
        JsonNode lots = issued.get("lines").get(0).get("lots");
        assertThat(lots).hasSize(2);
        assertThat(lots.get(0).get("lotNo").asString()).isEqualTo("A-early");
        assertThat(number(lots.get(0), "qtyIssued")).isEqualByComparingTo("400");
        assertThat(number(lots.get(1), "qtyIssued")).isEqualByComparingTo("600");
        assertThat(onHand(item, "S1")).isEqualByComparingTo("400");
        assertThat(onHand(item, "PH")).isEqualByComparingTo("0");

        JsonNode received = ok(200, call("POST", id(issued) + "/receive", COUNTER, receiveAll(issued)));
        assertThat(received.get("status").asString()).isEqualTo("RECEIVED");
        assertThat(onHand(item, "PH")).isEqualByComparingTo("1000");
        assertThat(jdbc.queryForObject("SELECT average_cost FROM pharmacy.stock_cost WHERE item_id = ? "
            + "AND location_code = 'PH'", BigDecimal.class, item)).isEqualByComparingTo("3");
        assertThat(variances(received)).isZero();
        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'pharmacy.transfer' "
            + "AND entity_id = ? ORDER BY id", String.class, received.get("id").asString()))
            .containsExactly("TRANSFER_REQUESTED", "TRANSFER_ISSUED", "TRANSFER_RECEIVED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE entity = 'pharmacy.transfer' "
            + "AND entity_id = ? AND ip_address IS NULL", Integer.class, received.get("id").asString())).isZero();
    }

    @Test
    void aPartIssueIsClosedByItsOneReceipt() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S2", "P1", FAR, "300", null);
        JsonNode requested = ok(201, call("POST", "", COUNTER, request("S2", item, "500", "G")));

        refused(409, call("POST", id(requested) + "/issue", KEEPER2, issue(requested, "400", "G")));
        assertThat(onHand(item, "S2")).isEqualByComparingTo("300");

        JsonNode issued = ok(200, call("POST", id(requested) + "/issue", KEEPER2, issue(requested, "300", "G")));
        assertThat(issued.get("status").asString()).isEqualTo("PART_ISSUED");
        refused(409, call("POST", id(issued) + "/issue", KEEPER2, issue(issued, "1", "G")));

        JsonNode received = ok(200, call("POST", id(issued) + "/receive", COUNTER, receiveAll(issued)));
        assertThat(received.get("status").asString()).isEqualTo("RECEIVED");
        assertThat(onHand(item, "PH")).isEqualByComparingTo("300");
    }

    @Test
    void shortAndDamagedGoodsStayOutOfStockAndAreRecordedForReview() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "V1", FAR, "100", "2");
        JsonNode requested = ok(201, call("POST", "", COUNTER, request("S1", item, "100", "G")));
        JsonNode issued = ok(200, call("POST", id(requested) + "/issue", KEEPER1, issue(requested, "100", "G")));

        JsonNode received = ok(200, call("POST", id(issued) + "/receive", COUNTER, receipt(issued, "90", "15")));

        assertThat(onHand(item, "PH")).isEqualByComparingTo("75");
        assertThat(jdbc.queryForMap("SELECT v.qty_short, v.qty_damaged FROM pharmacy.transfer_variance v "
            + "JOIN pharmacy.transfer_line l ON l.id = v.transfer_line_id WHERE l.transfer_id = ?",
            received.get("id").asLong()).values().toString()).isEqualTo("[10.000, 15.000]");
        JsonNode lot = received.get("lines").get(0).get("lots").get(0);
        assertThat(number(lot, "qtyShort")).isEqualByComparingTo("10");
        assertThat(number(lot, "qtyDamaged")).isEqualByComparingTo("15");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM pharmacy.transfer_variance"))
            .hasMessageContaining("append-only");
    }

    @Test
    void aDeliveryWithNothingUsableMovesNoStockIn() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "Z1", FAR, "50", null);
        JsonNode requested = ok(201, call("POST", "", COUNTER, request("S1", item, "50", "G")));
        JsonNode issued = ok(200, call("POST", id(requested) + "/issue", KEEPER1, issue(requested, "50", "G")));

        JsonNode received = ok(200, call("POST", id(issued) + "/receive", COUNTER, receipt(issued, "0", "0")));

        assertThat(received.get("status").asString()).isEqualTo("RECEIVED");
        assertThat(onHand(item, "PH")).isEqualByComparingTo("0");
        assertThat(variances(received)).isEqualTo(1);
    }

    @Test
    void theSenderRejectsAndTheCounterCancelsOnlyBeforeIssue() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "R1", FAR, "10", null);

        JsonNode first = ok(201, call("POST", "", COUNTER, request("S1", item, "5", "G")));
        refused(400, call("POST", id(first) + "/reject", KEEPER1, "{\"lockVersion\":0,\"reason\":\" \"}"));
        JsonNode rejected = ok(200, call("POST", id(first) + "/reject", KEEPER1,
            "{\"lockVersion\":0,\"reason\":\"Not stocked\"}"));
        assertThat(rejected.get("status").asString()).isEqualTo("REJECTED");
        assertThat(rejected.get("rejectReason").asString()).isEqualTo("Not stocked");
        refused(409, call("POST", id(rejected) + "/issue", KEEPER1, issue(rejected, "5", "G")));
        refused(409, call("POST", id(rejected) + "/cancel", COUNTER, version(rejected)));

        JsonNode second = ok(201, call("POST", "", COUNTER, request("S1", item, "5", "G")));
        JsonNode cancelled = ok(200, call("POST", id(second) + "/cancel", COUNTER, version(second)));
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        refused(409, call("POST", id(cancelled) + "/issue", KEEPER1, issue(cancelled, "5", "G")));

        JsonNode third = ok(201, call("POST", "", COUNTER, request("S1", item, "5", "G")));
        JsonNode issued = ok(200, call("POST", id(third) + "/issue", KEEPER1, issue(third, "5", "G")));
        refused(409, call("POST", id(issued) + "/cancel", COUNTER, version(issued)));
        refused(409, call("POST", id(issued) + "/reject", KEEPER1,
            "{\"lockVersion\":" + issued.get("lockVersion").asLong() + ",\"reason\":\"late\"}"));
        assertThat(onHand(item, "S1")).isEqualByComparingTo("5");

        assertThatThrownBy(() -> jdbc.update("UPDATE pharmacy.transfer SET status = 'REQUESTED' WHERE id = ?",
            rejected.get("id").asLong())).hasMessageContaining("finished transfer");
    }

    @Test
    void onlyTheSendingAndReceivingSidesSeeOrChangeATransfer() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "S-1", FAR, "10", null);
        JsonNode requested = ok(201, call("POST", "", COUNTER, request("S1", item, "5", "G")));

        refused(404, call("GET", id(requested), KEEPER2, null));
        refused(404, call("POST", id(requested) + "/issue", KEEPER2, issue(requested, "5", "G")));
        assertThat(ids(call("GET", "?size=100", KEEPER2, null))).doesNotContain(requested.get("id").asLong());
        assertThat(ids(call("GET", "?size=100", KEEPER1, null))).contains(requested.get("id").asLong());
        assertThat(ids(call("GET", "?size=100", COUNTER, null))).contains(requested.get("id").asLong());

        refused(403, call("POST", id(requested) + "/issue", COUNTER, issue(requested, "5", "G")));
        Who admin = new Who("7004", "transfer.issue:F,transfer.receive:F", "S1:VIEW");
        ok(200, call("GET", id(requested), admin, null));
        refused(403, call("POST", id(requested) + "/issue", admin, issue(requested, "5", "G")));

        JsonNode issued = ok(200, call("POST", id(requested) + "/issue", KEEPER1, issue(requested, "5", "G")));
        refused(403, call("POST", id(issued) + "/receive", KEEPER1, receiveAll(issued)));
        refused(403, call("POST", "", new Who("7005", "transfer.request:F", ""), request("S1", item, "1", "G")));
        refused(403, call("POST", "", new Who("7006", "patient.view:F", ""), request("S1", item, "1", "G")));
        refused(401, call("GET", "", new Who(null, "", ""), null));
    }

    @Test
    void badRequestsAndStaleOrRepeatedActionsAreRefused() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "I1", FAR, "100", null);

        refused(400, call("POST", "", COUNTER, request("PH", item, "1", "G")));
        refused(400, call("POST", "", COUNTER, request("S1", item, "0", "G")));
        refused(400, call("POST", "", COUNTER, request("S1", item, "1", "BOTTLE")));
        refused(400, call("POST", "", COUNTER, request("S1", item, "0.0000001", "KG")));

        String body = request("S1", item, "10", "G");
        JsonNode first = ok(201, call("POST", "", COUNTER, body));
        JsonNode again = ok(201, call("POST", "", COUNTER, body));
        assertThat(again.get("id").asLong()).isEqualTo(first.get("id").asLong());
        refused(409, call("POST", "", COUNTER, body.replace("\"qty\":10", "\"qty\":11")));

        refused(400, call("POST", id(first) + "/issue", KEEPER1, issue(first, "11", "G")));
        refused(400, call("POST", id(first) + "/issue", KEEPER1, issue(first, "0", "G")));
        refused(409, call("POST", id(first) + "/issue", KEEPER1,
            issue(first, "10", "G").replace("\"lockVersion\":0", "\"lockVersion\":9")));
        refused(409, call("POST", id(first) + "/receive", COUNTER, "{\"lockVersion\":0,\"lots\":["
            + lotEntry(1, 1, "1", "0") + "]}"));

        JsonNode issued = ok(200, call("POST", id(first) + "/issue", KEEPER1, issue(first, "10", "G")));
        refused(400, call("POST", id(issued) + "/receive", COUNTER, receipt(issued, "11", "0")));
        refused(400, call("POST", id(issued) + "/receive", COUNTER, receipt(issued, "5", "6")));
        assertThat(onHand(item, "PH")).isEqualByComparingTo("0");
    }

    @Test
    void textThatCannotBeStoredIsAValidationErrorNotAServerError() throws Exception {
        long item = StockTestData.item(jdbc);
        JsonNode requested = ok(201, call("POST", "", COUNTER, request("S1", item, "1", "G")));

        refused(400, call("POST", id(requested) + "/reject", KEEPER1, "{\"lockVersion\":0,\"reason\":\"\\u2003\"}"));
        refused(400, call("POST", id(requested) + "/reject", KEEPER1,
            "{\"lockVersion\":0,\"reason\":\"a\\u0000\"}"));
        refused(400, call("POST", "", COUNTER, request("S1", item, "1", "G\\u0000")));
        refused(400, call("POST", "", COUNTER, request("S1", item, "1", "G").replace("\"requestKey\":\"",
            "\"requestKey\":\"\\u0000")));
    }

    @Test
    void aBadUnitOnReceiptNamesTheReceiptField() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "U1", FAR, "10", null);
        JsonNode requested = ok(201, call("POST", "", COUNTER, request("S1", item, "10", "G")));
        JsonNode issued = ok(200, call("POST", id(requested) + "/issue", KEEPER1, issue(requested, "10", "G")));

        HttpResponse<String> response = call("POST", id(issued) + "/receive", COUNTER,
            receipt(issued, "10", "0").replace("\"G\"", "\"BOTTLE\""));

        refused(400, response);
        assertThat(response.body()).contains("lots.unitCode");
    }

    @Test
    void theSameRequestSentTwiceAtOnceMakesOneTransfer() throws Exception {
        long item = StockTestData.item(jdbc);
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 10; round++) {
                String body = request("S1", item, "1", "G");
                Callable<HttpResponse<String>> send = () -> call("POST", "", COUNTER, body);
                List<Long> made = new ArrayList<>();
                for (var response : pool.invokeAll(List.of(send, send))) {
                    made.add(ok(201, response.get()).get("id").asLong());
                }
                assertThat(made.get(0)).isEqualTo(made.get(1));
            }
        }
    }

    @Test
    void theDatabaseKeepsTheTransferRules() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "D1", FAR, "20", null);
        JsonNode requested = ok(201, call("POST", "", COUNTER, request("S1", item, "10", "G")));
        JsonNode issued = ok(200, call("POST", id(requested) + "/issue", KEEPER1, issue(requested, "10", "G")));
        long id = issued.get("id").asLong();
        long line = issued.get("lines").get(0).get("lineId").asLong();

        rejected("cannot go", "UPDATE pharmacy.transfer SET status = 'REJECTED', reject_reason = 'x' WHERE id = ?", id);
        rejected("cannot go", "UPDATE pharmacy.transfer SET status = 'CANCELLED', issued_by = NULL, "
            + "issued_at = NULL WHERE id = ?", id);
        rejected("cannot go", "UPDATE pharmacy.transfer SET status = 'REQUESTED', issued_by = NULL, "
            + "issued_at = NULL WHERE id = ?", id);
        rejected("who issued", "UPDATE pharmacy.transfer SET issued_by = 'other' WHERE id = ?", id);
        rejected("cannot change", "UPDATE pharmacy.transfer SET from_location_code = 'S2' WHERE id = ?", id);
        rejected("lines of", "UPDATE pharmacy.transfer_line SET qty_requested = 99 WHERE id = ?", line);
        rejected("drawn lots", "UPDATE pharmacy.transfer_line_lot SET qty_issued = 1 WHERE transfer_line_id = ?", line);
        rejected("drawn lots", "DELETE FROM pharmacy.transfer_line_lot WHERE transfer_line_id = ?", line);

        long open = ok(201, call("POST", "", COUNTER, request("S1", item, "1", "G"))).get("lines").get(0)
            .get("lineId").asLong();
        rejected("drawn lots", "UPDATE pharmacy.transfer_line_lot SET transfer_line_id = ? WHERE transfer_line_id = ?",
            open, line);

        ok(200, call("POST", id(issued) + "/receive", COUNTER, receipt(issued, "8", "0")));
        rejected("drawn lots", "UPDATE pharmacy.transfer_line_lot SET qty_received = 10, qty_damaged = 0 "
            + "WHERE transfer_line_id = ?", line);
        rejected("append-only", "UPDATE pharmacy.transfer_variance SET qty_short = 1 WHERE transfer_line_id = ?", line);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE pharmacy.transfer_variance"))
            .hasMessageContaining("append-only");
        rejected("transfer_variance_qty", "INSERT INTO pharmacy.transfer_variance (transfer_line_id, lot_id, "
            + "qty_short, qty_damaged, recorded_by) VALUES (?, 1, 0, 0, 'x')", line);
        rejected("transfer_variance_recorded_by_not_blank", "INSERT INTO pharmacy.transfer_variance "
            + "(transfer_line_id, lot_id, qty_short, qty_damaged, recorded_by) VALUES (?, 1, 1, 0, ' ')", line);
        rejected("transfer_variance_drawn_lot_fk", "INSERT INTO pharmacy.transfer_variance (transfer_line_id, lot_id, "
            + "qty_short, qty_damaged, recorded_by) VALUES (?, -1, 1, 0, 'x')", line);

        String insert = "INSERT INTO pharmacy.transfer (transfer_no, request_key, from_location_code, "
            + "to_location_code, requested_by) VALUES (?, ?, 'S1', 'PH', 'x')";
        String key = StockTestData.code();
        jdbc.update(insert, StockTestData.code(), key);
        rejected("never deleted", "DELETE FROM pharmacy.transfer WHERE request_key = ?", key);
        rejected("transfer_request_key", insert, StockTestData.code(), key);
        rejected("transfer_request_key_not_blank", insert, StockTestData.code(), " ");
    }

    @Test
    void aLotNumberTheCounterHasWithAnotherExpiryArrivesAsItsOwnLot() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "PH", "C1", FAR, "5", null);
        receive(item, "S1", "c1", FAR.minusYears(1), "10", null);

        JsonNode received = sendAndReceive(item, "10", () -> { });

        String own = "c1/" + received.get("transferNo").asString();
        assertThat(counterLots(item)).containsExactlyInAnyOrder("C1 AVAILABLE 5.000", own + " AVAILABLE 10.000");
    }

    @Test
    void goodsOfALotHeldSinceIssueNeverJoinUsableCounterStock() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "PH", "H1", FAR, "5", null);
        receive(item, "S1", "H1", FAR, "10", null);

        JsonNode received = sendAndReceive(item, "10", () -> jdbc.update(
            "UPDATE pharmacy.lot SET state = 'BLOCKED' WHERE item_id = ? AND location_code = 'S1'", item));

        String own = "H1/" + received.get("transferNo").asString();
        assertThat(counterLots(item)).containsExactlyInAnyOrder("H1 AVAILABLE 5.000", own + " BLOCKED 10.000");
    }

    @Test
    void aClashingLotNumberTooLongForTheSuffixIsCutToFit() throws Exception {
        long item = StockTestData.item(jdbc);
        String lotNo = "L".repeat(60);
        receive(item, "PH", lotNo, FAR, "5", null);
        receive(item, "S1", lotNo, FAR.minusYears(1), "10", null);

        JsonNode received = sendAndReceive(item, "10", () -> { });

        long senderLot = received.get("lines").get(0).get("lots").get(0).get("lotId").asLong();
        String suffix = "/" + senderLot + "/" + received.get("transferNo").asString();
        String own = "L".repeat(60 - suffix.length()) + suffix;
        assertThat(counterLots(item)).containsExactlyInAnyOrder(lotNo + " AVAILABLE 5.000", own + " AVAILABLE 10.000");
    }

    @Test
    void aMatchingLotNumberJoinsTheCounterLot() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "PH", "M1", FAR, "5", null);
        receive(item, "S1", "M1", FAR, "10", null);

        sendAndReceive(item, "10", () -> { });

        assertThat(counterLots(item)).containsExactly("M1 AVAILABLE 15.000");
    }

    @Test
    void aRetiredCounterLotIsNoClash() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "PH", "W1", FAR.minusYears(2), "5", null);
        takeBackAndRetire(item, "PH");
        receive(item, "S1", "W1", FAR, "10", null);

        sendAndReceive(item, "10", () -> { });

        assertThat(counterLots(item)).containsExactlyInAnyOrder("W1 AVAILABLE 0.000", "W1 AVAILABLE 10.000");
    }

    @Test
    void goodsFromALotRetiredSinceIssueArriveInQuarantineAndCanBeCorrected() throws Exception {
        long item = StockTestData.item(jdbc);
        receive(item, "S1", "X1", FAR, "10", null);

        sendAndReceive(item, "10", () -> takeBackAndRetire(item, "S1"));

        assertThat(counterLots(item)).containsExactly("X1 QUARANTINE 10.000");
        // The counter lot carries the wrong date too, so it must be open to the same correction.
        takeBackAndRetire(item, "PH");
    }

    // --- helpers

    /** The correction of a wrong expiry date (AHMS-268): reverse what took stock out first, then retire the lot. */
    private void takeBackAndRetire(long item, String location) {
        long lot = jdbc.queryForObject("SELECT id FROM pharmacy.lot WHERE item_id = ? AND location_code = ?",
            Long.class, item, location);
        stock.reverse(jdbc.queryForList("SELECT id FROM pharmacy.stock_ledger WHERE lot_id = ? ORDER BY qty",
            Long.class, lot), "TEST", "1", "tester");
        stock.retireLot(lot, "wrong expiry", "tester");
    }

    private JsonNode sendAndReceive(long item, String grams, Runnable inTransit) throws Exception {
        JsonNode requested = ok(201, call("POST", "", COUNTER, request("S1", item, grams, "G")));
        JsonNode issued = ok(200, call("POST", id(requested) + "/issue", KEEPER1, issue(requested, grams, "G")));
        inTransit.run();
        return ok(200, call("POST", id(issued) + "/receive", COUNTER, receiveAll(issued)));
    }

    private List<String> counterLots(long item) {
        return jdbc.queryForList("SELECT l.lot_no || ' ' || l.state || ' ' || b.on_hand FROM pharmacy.lot l "
            + "JOIN pharmacy.stock_balance b ON b.lot_id = l.id WHERE l.item_id = ? AND l.location_code = 'PH'",
            String.class, item);
    }

    private void rejected(String because, String sql, Object... args) {
        assertThatThrownBy(() -> jdbc.update(sql, args)).hasMessageContaining(because);
    }

    private void receive(long item, String location, String lotNo, LocalDate expiry, String grams, String cost) {
        stock.post(StockTestData.posting(StockLine.intoLot(MovementType.RECEIPT,
            new NewLot(item, location, lotNo, expiry, LotState.AVAILABLE), new BigDecimal(grams), "G",
            cost == null ? null : new BigDecimal(cost))));
    }

    private BigDecimal onHand(long item, String location) {
        return jdbc.queryForObject("SELECT coalesce(sum(b.on_hand), 0) FROM pharmacy.lot l "
            + "JOIN pharmacy.stock_balance b ON b.lot_id = l.id WHERE l.item_id = ? AND l.location_code = ?",
            BigDecimal.class, item, location);
    }

    private int variances(JsonNode transfer) {
        return jdbc.queryForObject("SELECT count(*) FROM pharmacy.transfer_variance v "
            + "JOIN pharmacy.transfer_line l ON l.id = v.transfer_line_id WHERE l.transfer_id = ?",
            Integer.class, transfer.get("id").asLong());
    }

    private static String request(String from, long item, String qty, String unit) {
        return "{\"requestKey\":\"" + StockTestData.code() + "\",\"fromLocation\":\"" + from
            + "\",\"toLocation\":\"PH\",\"lines\":[{\"itemId\":" + item + ",\"qty\":" + qty + ",\"unitCode\":\""
            + unit + "\"}]}";
    }

    private static String issue(JsonNode transfer, String qty, String unit) {
        return "{\"lockVersion\":" + transfer.get("lockVersion").asLong() + ",\"lines\":[{\"lineId\":"
            + transfer.get("lines").get(0).get("lineId").asLong() + ",\"qty\":" + qty + ",\"unitCode\":\"" + unit
            + "\"}]}";
    }

    private static String version(JsonNode transfer) {
        return "{\"lockVersion\":" + transfer.get("lockVersion").asLong() + "}";
    }

    private static String lotEntry(long lineId, long lotId, String received, String damaged) {
        return "{\"lineId\":" + lineId + ",\"lotId\":" + lotId + ",\"qtyReceived\":" + received
            + ",\"qtyDamaged\":" + damaged + ",\"unitCode\":\"G\"}";
    }

    /** Every drawn lot with the same received and damaged quantities. */
    private static String receipt(JsonNode transfer, String received, String damaged) {
        List<String> entries = new ArrayList<>();
        for (JsonNode line : transfer.get("lines")) {
            for (JsonNode lot : line.get("lots")) {
                entries.add(lotEntry(line.get("lineId").asLong(), lot.get("lotId").asLong(), received, damaged));
            }
        }
        return "{\"lockVersion\":" + transfer.get("lockVersion").asLong() + ",\"lots\":["
            + String.join(",", entries) + "]}";
    }

    private static String receiveAll(JsonNode transfer) {
        List<String> entries = new ArrayList<>();
        for (JsonNode line : transfer.get("lines")) {
            for (JsonNode lot : line.get("lots")) {
                entries.add(lotEntry(line.get("lineId").asLong(), lot.get("lotId").asLong(),
                    lot.get("qtyIssued").asString(), "0"));
            }
        }
        return "{\"lockVersion\":" + transfer.get("lockVersion").asLong() + ",\"lots\":["
            + String.join(",", entries) + "]}";
    }

    private static String id(JsonNode transfer) {
        return "/" + transfer.get("id").asLong();
    }

    private static BigDecimal number(JsonNode node, String field) {
        return new BigDecimal(node.get(field).asString());
    }

    private static List<Long> ids(HttpResponse<String> page) {
        List<Long> ids = new ArrayList<>();
        ok(200, page).get("items").forEach(row -> ids.add(row.get("id").asLong()));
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
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + BASE + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        if (who.user() != null) {
            request.header("X-Test-User", who.user()).header("X-Test-Grants", who.grants())
                .header("X-Test-Stores", who.stores());
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
