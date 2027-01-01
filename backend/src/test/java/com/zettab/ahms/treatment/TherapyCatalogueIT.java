package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.billing.Charge;
import com.zettab.ahms.billing.ChargeKind;
import com.zettab.ahms.billing.ChargeRequest;
import com.zettab.ahms.billing.ChargeService;
import com.zettab.ahms.billing.PayerType;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** AHMS-48: the therapy catalogue, maintained by an admin and priced from the price list. */
class TherapyCatalogueIT extends PostgresIntegrationTest {

    private static final String ADMIN = "settings.edit:F";
    private static final String PATH = "/api/v1/treatment/therapies";
    private static final String PRICES = "/api/v1/billing/price-items";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Clock clock;

    @Autowired
    ChargeService charges;

    private String admin;
    private String roomType;
    private String oil;

    @BeforeEach
    void setUp() throws Exception {
        admin = String.valueOf(jdbc.queryForObject("INSERT INTO core.app_user (username, display_name, status) "
            + "VALUES (?, 'Therapy Admin', 'ACTIVE') RETURNING id", Long.class, "t-" + UUID.randomUUID()));
        roomType = listItem("therapy_room_type");
        oil = listItem("therapy_oil");
    }

    private HttpResponse<String> send(String method, String path, String grants, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method,
                body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json");
        if (grants != null) {
            request.header("X-Test-User", admin).header("X-Test-Grants", grants);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String unique() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private String listItem(String list) throws Exception {
        String code = unique();
        HttpResponse<String> added = send("POST", "/api/v1/admin/reference-data/" + list + "/items", ADMIN,
            "{\"code\":\"" + code + "\",\"labels\":{\"en\":\"Test " + code + "\"}}");
        assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
        return code;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), NumberSequenceService.HOSPITAL_ZONE);
    }

    private String price(String amount) {
        return "{\"amount\":" + amount + ",\"effectiveFrom\":\"" + today() + "\",\"reason\":\"Test\"}";
    }

    private long priceItem(String category, String amount) throws Exception {
        HttpResponse<String> created = send("POST", PRICES, ADMIN, "{\"category\":\"" + category
            + "\",\"nameEn\":\"" + unique() + "\",\"price\":" + price(amount) + "}");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private Charge charge(long item) {
        String source = unique();
        return charges.emit(new ChargeRequest(1L, 1L, null, PayerType.PAYING, "test", source, source,
            ChargeKind.THERAPY, "Therapy", BigDecimal.ONE, item, today(), false, admin)).orElseThrow();
    }

    private ObjectNode therapy(long priceItem) {
        return JSON.createObjectNode().put("nameEn", unique()).put("nameSi", "පරීක්ෂණ").put("durationMinutes", 60)
            .put("roomType", roomType).put("staffCount", 2).put("priceItemId", priceItem).put("defaultOil", oil)
            .put("defaultTemperatureC", 40.5).put("usesHeat", true);
    }

    private JsonNode create(ObjectNode body) throws Exception {
        HttpResponse<String> created = send("POST", PATH, ADMIN, body.toString());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return JSON.readTree(created.body());
    }

    private JsonNode listed(long id) throws Exception {
        for (JsonNode row : JSON.readTree(send("GET", PATH, ADMIN, null).body())) {
            if (row.get("id").asLong() == id) {
                return row;
            }
        }
        throw new AssertionError("therapy " + id + " is not listed");
    }

    private void refused(HttpResponse<String> response, String field, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        JsonNode issue = JSON.readTree(response.body()).get("fieldErrors").get(0);
        assertThat(issue.get("field").asString()).isEqualTo(field);
        assertThat(issue.get("messageKey").asString()).isEqualTo("validation." + code);
    }

    private int audited(String action, long id) {
        return jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = ? AND entity = 'therapy' "
            + "AND entity_id = ?", Integer.class, action, String.valueOf(id));
    }

    @Test
    void aTherapyIsAddedAndListedWithTodaysPrice() throws Exception {
        ObjectNode body = therapy(priceItem("THERAPY", "1500.00"));
        long id = create(body).get("id").asLong();

        JsonNode row = listed(id);
        assertThat(row.get("nameEn").asString()).isEqualTo(body.get("nameEn").asString());
        assertThat(row.get("nameSi").asString()).isEqualTo("පරීක්ෂණ");
        assertThat(row.get("nameTa").isNull()).isTrue();
        assertThat(row.get("durationMinutes").asInt()).isEqualTo(60);
        assertThat(row.get("roomType").asString()).isEqualTo(roomType);
        assertThat(row.get("staffCount").asInt()).isEqualTo(2);
        assertThat(row.get("price").decimalValue()).isEqualByComparingTo("1500.00");
        assertThat(row.get("defaultOil").asString()).isEqualTo(oil);
        assertThat(row.get("defaultTemperatureC").decimalValue()).isEqualByComparingTo("40.5");
        assertThat(row.get("usesHeat").asBoolean()).isTrue();
        assertThat(row.get("active").asBoolean()).isTrue();
        assertThat(audited("THERAPY_CREATED", id)).isEqualTo(1);
    }

    @Test
    void theDefaultsAreOptional() throws Exception {
        ObjectNode body = therapy(priceItem("THERAPY", "100.00"));
        body.remove("defaultOil");
        body.remove("defaultTemperatureC");
        JsonNode created = create(body);
        assertThat(created.get("defaultOil").isNull()).isTrue();
        assertThat(created.get("defaultTemperatureC").isNull()).isTrue();
    }

    /** "Price changes apply to new charges only": the therapy holds no amount, and a charge keeps its own. */
    @Test
    void aPriceChangeShowsAtOnceAndLeavesEarlierChargesAlone() throws Exception {
        long item = priceItem("THERAPY", "1000.00");
        long id = create(therapy(item)).get("id").asLong();
        Charge before = charge(item);

        assertThat(send("POST", PRICES + "/" + item + "/prices", ADMIN, price("1100.00")).statusCode()).isEqualTo(201);

        assertThat(listed(id).get("price").decimalValue()).isEqualByComparingTo("1100.00");
        assertThat(jdbc.queryForObject("SELECT amount FROM billing.charge WHERE id = ?", BigDecimal.class,
            before.id())).isEqualByComparingTo("1000.00");
        assertThat(charge(item).amount()).isEqualTo(Money.of("1100.00"));
    }

    @Test
    void aTherapyIsChangedAndMadeInactive() throws Exception {
        long item = priceItem("THERAPY", "100.00");
        JsonNode created = create(therapy(item));
        long id = created.get("id").asLong();
        ObjectNode change = therapy(item).put("durationMinutes", 90).put("active", false)
            .put("lockVersion", created.get("lockVersion").asLong());

        HttpResponse<String> changed = send("PUT", PATH + "/" + id, ADMIN, change.toString());
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        assertThat(listed(id).get("durationMinutes").asInt()).isEqualTo(90);
        assertThat(listed(id).get("active").asBoolean()).isFalse();
        assertThat(audited("THERAPY_CHANGED", id)).isEqualTo(1);

        // The same version again: somebody else has changed it since.
        assertThat(send("PUT", PATH + "/" + id, ADMIN, change.toString()).statusCode()).isEqualTo(409);
        change.remove("lockVersion");
        refused(send("PUT", PATH + "/" + id, ADMIN, change.toString()), "lockVersion", "NotNull");
        assertThat(send("PUT", PATH + "/0", ADMIN, change.put("lockVersion", 0).toString()).statusCode())
            .isEqualTo(404);
    }

    @Test
    void aNameIsUsedOnce() throws Exception {
        long item = priceItem("THERAPY", "100.00");
        ObjectNode body = therapy(item);
        create(body);
        body.put("nameEn", " " + body.get("nameEn").asString().toLowerCase() + " ");
        assertThat(send("POST", PATH, ADMIN, body.toString()).statusCode()).isEqualTo(409);

        JsonNode other = create(therapy(item));
        body.put("lockVersion", other.get("lockVersion").asLong());
        assertThat(send("PUT", PATH + "/" + other.get("id").asLong(), ADMIN, body.toString()).statusCode())
            .isEqualTo(409);
    }

    @ParameterizedTest
    @CsvSource({"durationMinutes,9", "durationMinutes,181", "staffCount,0", "staffCount,5",
        "defaultTemperatureC,0", "defaultTemperatureC,101"})
    void aNumberOutsideItsRangeIsRefused(String field, int value) throws Exception {
        ObjectNode body = therapy(priceItem("THERAPY", "100.00")).put(field, value);
        refused(send("POST", PATH, ADMIN, body.toString()), field, "Range");
    }

    @Test
    void anUnknownRoomTypeOilOrPriceItemIsRefused() throws Exception {
        long item = priceItem("THERAPY", "100.00");
        refused(send("POST", PATH, ADMIN, therapy(item).put("roomType", "NOPE").toString()), "roomType", "Unknown");
        refused(send("POST", PATH, ADMIN, therapy(item).put("defaultOil", "NOPE").toString()), "defaultOil",
            "Unknown");
        refused(send("POST", PATH, ADMIN, therapy(0).toString()), "priceItemId", "Unknown");
        // A bed price is not a therapy price.
        refused(send("POST", PATH, ADMIN, therapy(priceItem("BED", "100.00")).toString()), "priceItemId", "Unknown");
    }

    /** An admin who retires a room type must still be able to change the therapies that have it. */
    @Test
    void aTherapyKeepsARoomTypeThatWasRetired() throws Exception {
        long item = priceItem("THERAPY", "100.00");
        JsonNode created = create(therapy(item));
        send("PUT", "/api/v1/admin/reference-data/therapy_room_type/items/" + roomType, ADMIN,
            "{\"labels\":{\"en\":\"Retired\"},\"sortOrder\":1,\"active\":false}");

        refused(send("POST", PATH, ADMIN, therapy(item).toString()), "roomType", "Unknown");
        assertThat(send("PUT", PATH + "/" + created.get("id").asLong(), ADMIN,
            therapy(item).put("lockVersion", created.get("lockVersion").asLong()).toString()).statusCode())
            .isEqualTo(200);
    }

    @Test
    void onlyAFullSettingsGrantOpensTheCatalogue() throws Exception {
        String body = therapy(priceItem("THERAPY", "100.00")).toString();
        for (String[] call : new String[][] {{"GET", PATH, null}, {"POST", PATH, body}, {"PUT", PATH + "/1", body}}) {
            assertThat(send(call[0], call[1], null, call[2]).statusCode()).as(call[0]).isEqualTo(401);
            assertThat(send(call[0], call[1], "therapy.session.record:F", call[2]).statusCode()).as(call[0])
                .isEqualTo(403);
            assertThat(send(call[0], call[1], "settings.edit:L", call[2]).statusCode()).as(call[0]).isEqualTo(403);
        }
    }
}
