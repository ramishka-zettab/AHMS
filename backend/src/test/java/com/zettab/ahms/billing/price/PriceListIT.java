package com.zettab.ahms.billing.price;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.billing.Charge;
import com.zettab.ahms.billing.ChargeKind;
import com.zettab.ahms.billing.ChargeRequest;
import com.zettab.ahms.billing.ChargeService;
import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.billing.PriceLookup;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.shared.money.Money;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-86: price items, their versions with effective dates, approval of large changes, and the lookup. */
class PriceListIT extends PostgresIntegrationTest {

    private static final String ADMIN = "settings.edit:F";
    private static final String PATH = "/api/v1/billing/price-items";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PriceLookup prices;

    @Autowired
    ChargeService charges;

    @Autowired
    Clock clock;

    private String finance;
    private String admin;

    @BeforeEach
    void users() {
        finance = user("Price Finance");
        admin = user("Price Admin");
    }

    /** A real account, as every signed-in user id is its number. */
    private String user(String name) {
        return String.valueOf(jdbc.queryForObject("INSERT INTO core.app_user (username, display_name, status) "
            + "VALUES (?, ?, 'ACTIVE') RETURNING id", Long.class, "p-" + UUID.randomUUID(), name));
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), NumberSequenceService.HOSPITAL_ZONE);
    }

    private HttpResponse<String> send(String method, String path, String user, String grants, String body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method,
                body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        if (user != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String price(String amount, LocalDate from, String reason) {
        return "{\"amount\":" + amount + ",\"effectiveFrom\":\"" + from + "\",\"reason\":\"" + reason + "\"}";
    }

    private long item(String amount) throws Exception {
        HttpResponse<String> created = send("POST", PATH, finance, ADMIN, "{\"category\":\"SERVICE\",\"nameEn\":\"S "
            + UUID.randomUUID() + "\",\"price\":" + price(amount, today(), "First price") + "}");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private JsonNode propose(long item, String amount, LocalDate from) throws Exception {
        HttpResponse<String> response =
            send("POST", PATH + "/" + item + "/prices", finance, ADMIN, price(amount, from, "Revised"));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private int decide(long version, String what, String user) throws Exception {
        return send("POST", "/api/v1/billing/prices/" + version + "/" + what, user, ADMIN, null).statusCode();
    }

    @Test
    void aPriceAppliesFromItsDateAndHistoryShowsWhatItReplaced() throws Exception {
        long item = item("500.00");
        propose(item, "550.00", today().plusDays(10));

        assertThat(prices.unitPrice(item, today().minusDays(1))).isEmpty();
        assertThat(prices.unitPrice(item, today())).contains(Money.of("500.00"));
        assertThat(prices.unitPrice(item, today().plusDays(10))).contains(Money.of("550.00"));
        JsonNode history = JSON.readTree(send("GET", PATH + "/" + item + "/prices", admin, ADMIN, null).body());
        assertThat(history.get(0).get("amount").decimalValue()).isEqualByComparingTo("550.00");
        assertThat(history.get(0).get("previousAmount").decimalValue()).isEqualByComparingTo("500.00");
        assertThat(history.get(0).get("proposedBy").asString()).isEqualTo(finance);
        assertThat(history.get(0).get("proposedByName").asString()).isEqualTo("Price Finance");
        assertThat(history.get(0).get("reason").asString()).isEqualTo("Revised");
    }

    @Test
    void aChangeAboveTheSettingWaitsForASecondPerson() throws Exception {
        long item = item("100.00");
        assertThat(propose(item, "130.00", today()).get("status").asString()).isEqualTo("APPROVED");
        JsonNode large = propose(item, "200.00", today());
        assertThat(large.get("status").asString()).isEqualTo("PENDING");
        assertThat(prices.unitPrice(item, today())).contains(Money.of("130.00"));
        long version = large.get("id").asLong();

        assertThat(decide(version, "approve", finance)).isEqualTo(409);
        assertThat(decide(version, "approve", admin)).isEqualTo(200);
        assertThat(decide(version, "approve", admin)).isEqualTo(409);
        assertThat(prices.unitPrice(item, today())).contains(Money.of("200.00"));
    }

    @Test
    void aRejectedChangeNeverAppliesAndOnlyOneMayWait() throws Exception {
        long item = item("100.00");
        long version = propose(item, "10.00", today()).get("id").asLong();
        assertThat(send("POST", PATH + "/" + item + "/prices", finance, ADMIN, price("105.00", today(), "x"))
            .statusCode()).isEqualTo(409);
        assertThat(decide(version, "reject", admin)).isEqualTo(200);
        assertThat(prices.unitPrice(item, today())).contains(Money.of("100.00"));
        assertThat(decide(version, "approve", admin)).isEqualTo(409);
    }

    @Test
    void anApprovalAfterTheStartDateIsRefused() throws Exception {
        long item = item("100.00");
        long version = jdbc.queryForObject("INSERT INTO billing.price_version (price_item_id, amount, effective_from, "
            + "reason, status, proposed_by, proposed_at) VALUES (?, 500, ?, 'late', 'PENDING', 'someone', now()) "
            + "RETURNING id", Long.class, item, java.sql.Date.valueOf(today().minusDays(1)));
        assertThat(decide(version, "approve", admin)).isEqualTo(409);
    }

    @Test
    void reasonDateAndAmountAreChecked() throws Exception {
        long item = item("100.00");
        for (String body : new String[] {price("110.00", today(), "  "), price("110.00", today().minusDays(1), "x"),
                price("-1", today(), "x"), price("1.005", today(), "x")}) {
            assertThat(send("POST", PATH + "/" + item + "/prices", finance, ADMIN, body).statusCode())
                .as(body).isEqualTo(400);
        }
        assertThat(send("POST", PATH + "/999999999/prices", finance, ADMIN, price("1", today(), "x")).statusCode())
            .isEqualTo(404);
    }

    @Test
    void anItemThatStartsLaterStillNeedsApprovalForALargeChange() throws Exception {
        HttpResponse<String> created = send("POST", PATH, finance, ADMIN, "{\"category\":\"SERVICE\",\"nameEn\":\"L "
            + UUID.randomUUID() + "\",\"price\":" + price("500", today().plusDays(10), "First") + "}");
        long item = JSON.readTree(created.body()).get("id").asLong();

        assertThat(propose(item, "999999", today()).get("status").asString()).isEqualTo("PENDING");
        assertThat(prices.unitPrice(item, today())).isEmpty();
    }

    @Test
    void anItemThatStartsLaterIsComparedWithThePriceThatWillApply() throws Exception {
        HttpResponse<String> created = send("POST", PATH, finance, ADMIN, "{\"category\":\"SERVICE\",\"nameEn\":\"R "
            + UUID.randomUUID() + "\",\"price\":" + price("1000", today().plusDays(30), "First") + "}");
        long item = JSON.readTree(created.body()).get("id").asLong();
        long lower = propose(item, "100", today().plusDays(30)).get("id").asLong();
        assertThat(decide(lower, "approve", admin)).isEqualTo(200);

        assertThat(propose(item, "1000", today()).get("status").asString()).isEqualTo("PENDING");
    }

    @Test
    void unusableInputIsRefusedNotStoredOrCrashed() throws Exception {
        long item = item("100.00");
        LocalDate farAway = LocalDate.of(20000, 1, 1);
        for (String body : new String[] {price("1e2147483647", today(), "x"), price("1e13", today(), "x"),
                price("1", today(), "a\\u0000b"), price("1", farAway, "x")}) {
            assertThat(send("POST", PATH + "/" + item + "/prices", finance, ADMIN, body).statusCode())
                .as(body).isEqualTo(400);
        }
        for (String name : new String[] {"nameEn", "nameSi", "nameTa"}) {
            String body = "{\"category\":\"OIL\",\"nameEn\":\"N " + UUID.randomUUID() + "\",\"" + name
                + "\":\"a\\u0000b\",\"price\":" + price("1", today(), "x") + "}";
            assertThat(send("POST", PATH, finance, ADMIN, body).statusCode()).as(name).isEqualTo(400);
        }
        String huge = "{\"category\":\"OIL\",\"nameEn\":\"H " + UUID.randomUUID() + "\",\"price\":"
            + price("1e2147483647", today(), "x") + "}";
        assertThat(send("POST", PATH, finance, ADMIN, huge).statusCode()).isEqualTo(400);
    }

    @Test
    void aWaitingPriceCannotBeDecidedWithoutSayingWho() throws Exception {
        long item = item("100.00");
        long version = propose(item, "900", today()).get("id").asLong();
        for (String status : new String[] {"APPROVED", "REJECTED"}) {
            assertThatThrownBy(() -> jdbc.update("UPDATE billing.price_version SET status = ? WHERE id = ?", status,
                version)).hasMessageContaining("a decision names who made it");
        }
    }

    @Test
    void aRowNamingNoAccountStillLists() throws Exception {
        long item = item("100.00");
        jdbc.update("INSERT INTO billing.price_version (price_item_id, amount, effective_from, reason, status, "
            + "proposed_by, proposed_at, decided_by, decided_at) "
            + "VALUES (?, 1, ?, 'x', 'REJECTED', 'import', now(), 'import', now())", item, today());

        assertThat(send("GET", PATH + "/" + item + "/prices", admin, ADMIN, null).statusCode()).isEqualTo(200);
    }

    @Test
    void onlyAFullSettingsGrantMayReadOrChangePrices() throws Exception {
        assertThat(send("GET", PATH, null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", PATH, finance, "invoice.create:F", null).statusCode()).isEqualTo(403);
        assertThat(send("GET", PATH, finance, "settings.edit:L", null).statusCode()).isEqualTo(403);
        assertThat(send("GET", PATH, finance, ADMIN, null).statusCode()).isEqualTo(200);
    }

    @Test
    void theListShowsThePriceInForceAndTheOneWaiting() throws Exception {
        long item = item("100.00");
        propose(item, "400.00", today());
        JsonNode list = JSON.readTree(send("GET", PATH, admin, ADMIN, null).body());
        JsonNode row = list.valueStream().filter(i -> i.get("id").asLong() == item).findFirst().orElseThrow();
        assertThat(row.get("price").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(row.get("pending").get("amount").decimalValue()).isEqualByComparingTo("400.00");
    }

    @Test
    void aChargeTakesItsPriceFromTheListForTheServiceDate() throws Exception {
        long item = item("250.00");
        Charge charge = charges.emit(new ChargeRequest(1L, 1L, null, PayerType.PAYING, "test", item + "",
            "price-list-" + item, ChargeKind.SERVICE, "Service", new BigDecimal("2"), item, today(), false, finance))
            .orElseThrow();
        assertThat(charge.amount()).isEqualTo(Money.of("500.00"));
    }

    @Test
    void aRecordedPriceIsNeverEditedOrDeleted() throws Exception {
        long item = item("100.00");
        assertThatThrownBy(() -> jdbc.update("UPDATE billing.price_version SET amount = 1 WHERE price_item_id = ?",
            item)).hasMessageContaining("a recorded price is never changed");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM billing.price_version WHERE price_item_id = ?", item))
            .hasMessageContaining("never");
    }
}
