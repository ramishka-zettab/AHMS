package com.zettab.ahms.pharmacy.stock;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.pharmacy.LotState;
import com.zettab.ahms.pharmacy.MovementType;
import com.zettab.ahms.pharmacy.NewLot;
import com.zettab.ahms.pharmacy.PostedMovement;
import com.zettab.ahms.pharmacy.StockLine;
import com.zettab.ahms.pharmacy.StockPosting;
import com.zettab.ahms.pharmacy.StockService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingOverrides;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.support.MutableClock;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Pharmacy counter stock ledger view and alerts (AHMS-133). Synthetic data only. The database is shared and ledger
 * rows cannot be deleted, so each test looks at its own items and compares summary counts as differences.
 */
class StockViewIT extends PostgresIntegrationTest {

    private static final String BASE = "/api/v1/pharmacy/stock";
    private static final String GRANT = "inventory.view:F";
    /** 10:00 on 2030-03-10 in Colombo. */
    private static final Instant NOW = Instant.parse("2030-03-10T04:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2030, 3, 10);
    private static final LocalDate FAR = LocalDate.of(2099, 1, 31);

    @Value("${local.server.port}")
    int port;

    @Autowired
    private StockService stock;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private SettingsService settings;

    @Autowired
    private ObjectMapper json;

    @BeforeEach
    void freeze() {
        clock.set(NOW);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    // --- helpers

    private static String code() {
        return "V" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private long item() {
        return item(code(), "Test item");
    }

    /** A new item kept in grams. */
    private long item(String code, String name) {
        return jdbc.queryForObject("WITH i AS (INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, "
            + "visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
            + "VALUES (?, ?, false, false, false, false, 'G', 'G', 'G') RETURNING id), "
            + "c AS (INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) "
            + "SELECT i.id, 'G', 1 FROM i) SELECT id FROM i", Long.class, code, name);
    }

    private PostedMovement post(StockLine line, Instant eventAt) {
        return stock.post(new StockPosting(code(), "TEST", "1", "tester", eventAt, List.of(line))).get(0);
    }

    private PostedMovement receive(long item, String location, String lotNo, LocalDate expiry, String grams) {
        return post(StockLine.intoLot(MovementType.RECEIPT,
            new NewLot(item, location, lotNo, expiry, LotState.AVAILABLE), new BigDecimal(grams), "G",
            new BigDecimal("2")), null);
    }

    private PostedMovement receive(long item, String lotNo, LocalDate expiry, String grams) {
        return receive(item, "PH", lotNo, expiry, grams);
    }

    private PostedMovement take(MovementType type, long lotId, String signedGrams) {
        return post(StockLine.ofLot(type, lotId, new BigDecimal(signedGrams), "G"), null);
    }

    private HttpResponse<String> send(String method, String path, String user, String grants) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .method(method, "GET".equals(method) ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString("{}"));
        if (user != null) {
            request.header("X-Test-User", user);
        }
        if (grants != null) {
            request.header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String newUser() {
        return "test-" + UUID.randomUUID();
    }

    private JsonNode get(String path) throws Exception {
        HttpResponse<String> response = send("GET", BASE + path, newUser(), GRANT);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private int status(String path) throws Exception {
        return send("GET", BASE + path, newUser(), GRANT).statusCode();
    }

    private static List<JsonNode> rows(JsonNode array) {
        List<JsonNode> rows = new ArrayList<>();
        array.forEach(rows::add);
        return rows;
    }

    private static BigDecimal number(JsonNode row, String field) {
        return row.get(field).decimalValue();
    }

    /** The lot numbers of one item in the list of all expired or expiring lots, over every page. */
    private List<String> lotsWith(String status, long item) throws Exception {
        List<String> found = new ArrayList<>();
        JsonNode page;
        int next = 0;
        do {
            page = get("/lots?status=" + status + "&size=100&page=" + next++);
            rows(page.get("items")).stream().filter(row -> row.get("itemId").asLong() == item)
                .forEach(row -> found.add(row.get("lotNo").asString()));
        } while (next < page.get("totalPages").asInt());
        return found;
    }

    private JsonNode itemRow(long item) throws Exception {
        return get("/items/" + item + "/lots").get("item");
    }

    // --- ledger

    @Test
    void theLedgerShowsEveryMovementWithTheBalanceAfterIt() throws Exception {
        long item = item();
        long lot = receive(item, "L1", FAR, "100").lotId();
        long dispense = take(MovementType.DISPENSE, lot, "-30").ledgerId();
        take(MovementType.WRITE_OFF, lot, "-5");
        stock.reverse(List.of(dispense), "TEST", "2", "tester");
        receive(item, "L2", FAR, "10");

        List<JsonNode> ledger = rows(get("/items/" + item + "/ledger").get("items"));
        assertThat(ledger).extracting(row -> row.get("type").asString())
            .containsExactly("RECEIPT", "DISPENSE", "WRITE_OFF", "DISPENSE", "RECEIPT");
        assertThat(ledger).extracting(row -> number(row, "qty").intValue()).containsExactly(10, 30, -5, -30, 100);
        assertThat(ledger).extracting(row -> number(row, "balance").intValue()).containsExactly(105, 95, 65, 70, 100);
        assertThat(ledger.get(1).get("reversesId").asLong()).isEqualTo(dispense);
        assertThat(ledger.get(0).get("lotNo").asString()).isEqualTo("L2");
        assertThat(ledger.get(0).get("expiryDate").asString()).isEqualTo(FAR.toString());
        assertThat(ledger.get(0).get("refType").asString()).isEqualTo("TEST");

        BigDecimal onHand = jdbc.queryForObject("SELECT sum(b.on_hand) FROM pharmacy.stock_balance b "
            + "JOIN pharmacy.lot l ON l.id = b.lot_id WHERE l.item_id = ? AND l.location_code = 'PH'",
            BigDecimal.class, item);
        assertThat(number(ledger.get(0), "balance")).isEqualByComparingTo(onHand);
    }

    @Test
    void balancesStayRightAcrossAPageBoundary() throws Exception {
        long item = item();
        for (String grams : List.of("1", "2", "4", "8", "16")) {
            receive(item, "L1", FAR, grams);
        }
        JsonNode second = get("/items/" + item + "/ledger?page=1&size=2");
        assertThat(rows(second.get("items"))).extracting(row -> number(row, "balance").intValue())
            .containsExactly(7, 3);
        assertThat(second.get("totalItems").asInt()).isEqualTo(5);
        assertThat(second.get("totalPages").asInt()).isEqualTo(3);
        assertThat(rows(get("/items/" + item + "/ledger?page=2&size=2").get("items")))
            .extracting(row -> number(row, "balance").intValue()).containsExactly(1);
    }

    @Test
    void aBackDatedMovementKeepsItsPostingOrder() throws Exception {
        long item = item();
        long lot = receive(item, "L1", FAR, "10").lotId();
        Instant yesterday = NOW.minusSeconds(86_400);
        post(StockLine.ofLot(MovementType.DISPENSE, lot, new BigDecimal("-4"), "G"), yesterday);

        List<JsonNode> ledger = rows(get("/items/" + item + "/ledger").get("items"));
        assertThat(ledger).extracting(row -> number(row, "balance").intValue()).containsExactly(6, 10);
        assertThat(ledger.get(0).get("eventAt").asString()).isEqualTo(yesterday.toString());
        assertThat(ledger.get(0).get("enteredAt").asString()).isNotEqualTo(yesterday.toString());
    }

    @Test
    void everyMovementSaysWhoMadeIt() throws Exception {
        String name = "Synthetic Pharmacist " + code();
        long user = jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, ?) RETURNING id", Long.class,
            "it-" + UUID.randomUUID(), name);
        long item = item();
        // Newest first below, so these are listed in reverse.
        for (String stored : List.of(String.valueOf(user), String.valueOf(Long.MAX_VALUE), "99999999999999999999",
                "sync-job")) {
            stock.post(new StockPosting(code(), "TEST", "1", stored, null, List.of(StockLine.intoLot(
                MovementType.RECEIPT, new NewLot(item, "PH", "L1", FAR, LotState.AVAILABLE), BigDecimal.ONE, "G",
                null))));
        }

        assertThat(rows(get("/items/" + item + "/ledger").get("items"))).extracting(row -> row.get("by").asString())
            .containsExactly("sync-job", "99999999999999999999", String.valueOf(Long.MAX_VALUE), name);
    }

    @Test
    void theStockViewCannotChangeAnything() throws Exception {
        long item = item();
        receive(item, "L1", FAR, "10");
        for (String method : List.of("POST", "PUT", "PATCH", "DELETE")) {
            for (String path : List.of("/items", "/items/" + item + "/ledger", "/items/" + item + "/lots", "/lots",
                    "/alerts")) {
                assertThat(send(method, BASE + path, newUser(), GRANT).statusCode()).as(method + " " + path)
                    .isIn(404, 405);
            }
        }
        assertThat(number(itemRow(item), "onHand")).isEqualByComparingTo("10");
    }

    // --- items and lots

    @Test
    void anItemShowsWhatIsOnHandAndWhatIsUsable() throws Exception {
        String code = code();
        long item = item(code, "Synthetic powder " + code);
        receive(item, "GOOD", FAR, "10");
        receive(item, "OLD", TODAY.minusDays(1), "20");
        long held = receive(item, "HELD", FAR, "40").lotId();
        jdbc.update("UPDATE pharmacy.lot SET state = 'BLOCKED' WHERE id = ?", held);

        JsonNode found = get("/items?q=" + code.toLowerCase());
        assertThat(found.get("totalItems").asInt()).isEqualTo(1);
        JsonNode row = found.get("items").get(0);
        assertThat(row.get("itemId").asLong()).isEqualTo(item);
        assertThat(row.get("code").asString()).isEqualTo(code);
        assertThat(row.get("nameEn").asString()).isEqualTo("Synthetic powder " + code);
        assertThat(row.get("baseUnit").asString()).isEqualTo("G");
        assertThat(number(row, "onHand")).isEqualByComparingTo("70");
        assertThat(number(row, "usable")).isEqualByComparingTo("10");
    }

    @Test
    void theBatchesAreEarliestExpiryFirstAndLeaveOutEmptyOnes() throws Exception {
        long item = item();
        receive(item, "LATE", FAR, "1");
        receive(item, "SOON", TODAY.plusDays(5), "2");
        receive(item, "OLD", TODAY.minusDays(1), "3");
        long empty = receive(item, "GONE", TODAY.plusDays(1), "4").lotId();
        take(MovementType.DISPENSE, empty, "-4");

        List<JsonNode> lots = rows(get("/items/" + item + "/lots").get("lots"));
        assertThat(lots).extracting(row -> row.get("lotNo").asString()).containsExactly("OLD", "SOON", "LATE");
        assertThat(lots).extracting(row -> row.get("expired").asBoolean()).containsExactly(true, false, false);
        assertThat(lots).extracting(row -> row.get("expiring").asBoolean()).containsExactly(false, true, false);
        assertThat(lots.get(0).get("state").asString()).isEqualTo("AVAILABLE");
    }

    @Test
    void stockAtAStoreNeverAppears() throws Exception {
        long item = item();
        receive(item, "PH-LOT", FAR, "10");
        receive(item, "S1", "S1-LOT", TODAY.minusDays(1), "20");
        receive(item, "S2", "S2-LOT", TODAY.plusDays(1), "30");

        assertThat(number(itemRow(item), "onHand")).isEqualByComparingTo("10");
        assertThat(rows(get("/items/" + item + "/ledger").get("items")))
            .extracting(row -> row.get("lotNo").asString()).containsExactly("PH-LOT");
        assertThat(number(get("/items/" + item + "/ledger").get("items").get(0), "balance"))
            .isEqualByComparingTo("10");
        assertThat(lotsWith("EXPIRED", item)).isEmpty();
        assertThat(lotsWith("EXPIRING", item)).isEmpty();
    }

    @Test
    void anItemWithNoCounterStockIs404() throws Exception {
        long item = item();
        receive(item, "S1", "S1-LOT", FAR, "20");
        for (String path : List.of("/items/" + item + "/ledger", "/items/" + item + "/lots",
                "/items/" + Long.MAX_VALUE + "/lots")) {
            assertThat(status(path)).as(path).isEqualTo(404);
        }
    }

    // --- retired lots (AHMS-268)

    @Test
    void aRetiredLotStaysInTheLedgerButCountsNowhere() throws Exception {
        long item = item();
        PostedMovement wrong = receive(item, "L1", TODAY.minusDays(1), "10");
        stock.reverse(List.of(wrong.ledgerId()), "TEST", "2", "tester");
        stock.retireLot(wrong.lotId(), "synthetic wrong expiry", "tester");
        receive(item, "L1", FAR, "7");

        assertThat(number(itemRow(item), "onHand")).isEqualByComparingTo("7");
        assertThat(number(itemRow(item), "usable")).isEqualByComparingTo("7");
        assertThat(rows(get("/items/" + item + "/lots").get("lots")))
            .extracting(row -> row.get("expiryDate").asString()).containsExactly(FAR.toString());
        assertThat(lotsWith("EXPIRED", item)).isEmpty();
        List<JsonNode> ledger = rows(get("/items/" + item + "/ledger").get("items"));
        assertThat(ledger).extracting(row -> number(row, "balance").intValue()).containsExactly(7, 0, 10);
        assertThat(ledger).extracting(row -> row.get("expiryDate").asString())
            .containsExactly(FAR.toString(), TODAY.minusDays(1).toString(), TODAY.minusDays(1).toString());
    }

    // --- low stock

    private void level(long item, String location, String grams) {
        jdbc.update("INSERT INTO pharmacy.item_reorder_level (item_id, location_code, reorder_level) "
            + "VALUES (?, ?, ?)", item, location, new BigDecimal(grams));
    }

    /** The item as the list shows it, or null when the list does not have it. */
    private JsonNode listed(String code, boolean lowOnly) throws Exception {
        JsonNode items = get("/items?q=" + code + "&lowOnly=" + lowOnly).get("items");
        return items.isEmpty() ? null : items.get(0);
    }

    /** An item with stock at the counter and, unless null, a counter reorder level. */
    private String counterItem(String usableGrams, String reorderLevel) {
        String code = code();
        long item = item(code, "Low test " + code);
        if (usableGrams != null) {
            receive(item, "L1", FAR, usableGrams);
        }
        if (reorderLevel != null) {
            level(item, "PH", reorderLevel);
        }
        return code;
    }

    @Test
    void stockAtOrBelowTheCounterLevelIsLow() throws Exception {
        for (var expected : List.of(new String[] {"11", "false"}, new String[] {"10", "true"},
                new String[] {"9", "true"})) {
            String code = counterItem(expected[0], "10");
            JsonNode row = listed(code, false);
            assertThat(number(row, "reorderLevel")).isEqualByComparingTo("10");
            assertThat(row.get("low").asBoolean()).as(expected[0]).isEqualTo(Boolean.parseBoolean(expected[1]));
            assertThat(listed(code, true) != null).as(expected[0]).isEqualTo(Boolean.parseBoolean(expected[1]));
        }
    }

    @Test
    void anItemWithALevelAndNoBatchIsLowAtZero() throws Exception {
        String code = counterItem(null, "10");
        JsonNode row = listed(code, true);
        assertThat(number(row, "onHand")).isEqualByComparingTo("0");
        assertThat(number(row, "usable")).isEqualByComparingTo("0");
        long item = row.get("itemId").asLong();
        assertThat(rows(get("/items/" + item + "/lots").get("lots"))).isEmpty();
        assertThat(rows(get("/items/" + item + "/ledger").get("items"))).isEmpty();
    }

    @Test
    void anItemWithNoCounterLevelIsNeverLow() throws Exception {
        String code = counterItem("1", null);
        long item = listed(code, false).get("itemId").asLong();
        level(item, "S2", "100");
        assertThat(listed(code, false).get("low").asBoolean()).isFalse();
        assertThat(listed(code, false).get("reorderLevel").isNull()).isTrue();
        assertThat(listed(code, true)).isNull();

        String storeOnly = counterItem(null, null);
        level(jdbc.queryForObject("SELECT id FROM pharmacy.item WHERE code = ?", Long.class, storeOnly), "S2", "100");
        assertThat(listed(storeOnly, false)).isNull();
    }

    @Test
    void anInactiveItemNeverAlerts() throws Exception {
        String stocked = counterItem("1", "10");
        String empty = counterItem(null, "10");
        jdbc.update("UPDATE pharmacy.item SET active = false WHERE code IN (?, ?)", stocked, empty);
        assertThat(listed(stocked, false).get("low").asBoolean()).isFalse();
        assertThat(listed(stocked, true)).isNull();
        assertThat(listed(empty, false)).isNull();
    }

    @Test
    void expiredAndBlockedStockDoesNotCountTowardsTheLevel() throws Exception {
        String code = counterItem("5", "10");
        long item = listed(code, false).get("itemId").asLong();
        receive(item, "OLD", TODAY.minusDays(1), "50");
        long held = receive(item, "HELD", FAR, "50").lotId();
        jdbc.update("UPDATE pharmacy.lot SET state = 'BLOCKED' WHERE id = ?", held);

        JsonNode row = listed(code, true);
        assertThat(number(row, "onHand")).isEqualByComparingTo("105");
        assertThat(number(row, "usable")).isEqualByComparingTo("5");
        assertThat(row.get("low").asBoolean()).isTrue();
    }

    @Test
    void theLowStockCountIsTheItemsTheListFlags() throws Exception {
        long before = get("/alerts").get("lowStock").asLong();
        counterItem("1", "10");
        counterItem(null, "10");
        counterItem("11", "10");
        long after = get("/alerts").get("lowStock").asLong();
        assertThat(after - before).isEqualTo(2);
        assertThat(get("/items?lowOnly=true&size=1").get("totalItems").asLong()).isEqualTo(after);
    }

    // --- expiry

    @Test
    void expiryIsJudgedOnTheColomboDayAndTheWarningSetting() throws Exception {
        long item = item();
        receive(item, "YESTERDAY", TODAY.minusDays(1), "1");
        receive(item, "TODAY", TODAY, "1");
        receive(item, "DAY90", TODAY.plusDays(90), "1");
        receive(item, "DAY91", TODAY.plusDays(91), "1");
        long empty = receive(item, "EMPTY", TODAY.minusDays(3), "1").lotId();
        take(MovementType.WRITE_OFF, empty, "-1");

        try (SettingOverrides setting = new SettingOverrides(jdbc, settings)) {
            setting.set(SettingKeys.LIMITS_EXPIRY_WARNING, "90");
            assertThat(lotsWith("EXPIRED", item)).containsExactly("YESTERDAY");
            assertThat(lotsWith("EXPIRING", item)).containsExactly("TODAY", "DAY90");

            clock.set(Instant.parse("2030-03-10T18:29:00Z"));       // 23:59 on the 10th in Colombo
            assertThat(lotsWith("EXPIRED", item)).containsExactly("YESTERDAY");
            clock.set(Instant.parse("2030-03-10T18:30:00Z"));       // midnight: the 11th
            assertThat(lotsWith("EXPIRED", item)).containsExactly("YESTERDAY", "TODAY");
            assertThat(lotsWith("EXPIRING", item)).containsExactly("DAY90", "DAY91");
            clock.set(NOW);

            setting.set(SettingKeys.LIMITS_EXPIRY_WARNING, "91");
            assertThat(lotsWith("EXPIRING", item)).containsExactly("TODAY", "DAY90", "DAY91");

            setting.set(SettingKeys.LIMITS_EXPIRY_WARNING, null);
            receive(item, "FAR", FAR, "1");
            assertThat(lotsWith("EXPIRING", item)).containsExactly("TODAY", "DAY90", "DAY91", "FAR");
            assertThat(get("/alerts").get("warningDays").isNull()).isTrue();
        }
    }

    @Test
    void theAlertCountsCountLotsAtTheCounterWithStock() throws Exception {
        JsonNode before = get("/alerts");
        long item = item();
        receive(item, "OLD", TODAY.minusDays(1), "1");
        long held = receive(item, "SOON", TODAY.plusDays(2), "1").lotId();
        jdbc.update("UPDATE pharmacy.lot SET state = 'QUARANTINE' WHERE id = ?", held);
        receive(item, "S1", "S1-OLD", TODAY.minusDays(1), "1");

        JsonNode after = get("/alerts");
        assertThat(after.get("asOf").asString()).isEqualTo(TODAY.toString());
        assertThat(after.get("warningDays").asInt()).isEqualTo(90);
        assertThat(after.get("expired").asLong() - before.get("expired").asLong()).isEqualTo(1);
        assertThat(after.get("expiring").asLong() - before.get("expiring").asLong()).isEqualTo(1);
        assertThat(lotsWith("EXPIRING", item)).containsExactly("SOON");
    }

    // --- who may look

    @Test
    void notSignedInIs401() throws Exception {
        assertThat(send("GET", BASE + "/alerts", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void withoutTheKeyItIs403AndAudited() throws Exception {
        String user = newUser();
        assertThat(send("GET", BASE + "/items", user, "inventory.adjust:F").statusCode()).isEqualTo(403);
        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE user_id = ?", String.class, user))
            .containsExactly("ACCESS_REFUSED");
    }

    @Test
    void aLimitedGrantIsRefusedEverywhere() throws Exception {
        long item = item();
        receive(item, "L1", FAR, "1");
        for (String path : List.of("/items", "/items/" + item + "/ledger", "/items/" + item + "/lots",
                "/lots?status=EXPIRED", "/alerts")) {
            assertThat(send("GET", BASE + path, newUser(), "inventory.view:L").statusCode()).as(path).isEqualTo(403);
        }
    }

    @Test
    void noCostIsEverReturned() throws Exception {
        long item = item();
        receive(item, "L1", TODAY.minusDays(1), "1");
        for (String path : List.of("/items", "/items/" + item + "/ledger", "/items/" + item + "/lots",
                "/lots?status=EXPIRED", "/alerts")) {
            assertThat(send("GET", BASE + path, newUser(), GRANT).body()).as(path).doesNotContainIgnoringCase("cost");
        }
    }

    @Test
    void badInputIs400() throws Exception {
        for (String path : List.of("/lots", "/lots?status=LOW", "/lots?status=EXPIRED&page=-1",
                "/items?size=0", "/items?q=" + "a".repeat(201), "/items?lowOnly=maybe", "/items/abc/ledger")) {
            assertThat(status(path)).as(path).isEqualTo(400);
        }
    }
}
