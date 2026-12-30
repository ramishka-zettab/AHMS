package com.zettab.ahms.pharmacy.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.pharmacy.LotState;
import com.zettab.ahms.pharmacy.MovementType;
import com.zettab.ahms.pharmacy.NewLot;
import com.zettab.ahms.pharmacy.StockLine;
import com.zettab.ahms.pharmacy.StockPosting;
import com.zettab.ahms.pharmacy.StockService;
import com.zettab.ahms.refdata.NewRefItem;
import com.zettab.ahms.refdata.RefLabels;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Head Office store item import and stock view (AHMS-142). Synthetic data only. */
class Store1ApiIT extends PostgresIntegrationTest {

    private static final String BASE = "/api/v1/stores/store1";
    private static final String CHECK = BASE + "/items/import/check";
    private static final String IMPORT = BASE + "/items/import";
    private static final String HEADER = "name_en,unit,carton_size,reorder_level";
    private static final String VIEW = "store1.view:F";
    private static final String RECEIVE = "store1.receive:F";
    private static final String KEEPER = "S1:FULL";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReferenceDataService referenceData;

    @Autowired
    StockService stock;

    @Autowired
    TransactionTemplate transaction;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void forms() {
        if (referenceData.find("medicine_form").orElseThrow().items().stream()
                .noneMatch(i -> i.code().equals("IT_SYRUP"))) {
            referenceData.addItem("medicine_form", new NewRefItem("IT_SYRUP", new RefLabels("IT_SYRUP", null, null),
                null), "tester", null);
        }
    }

    /** Stored in ml, given out by the 100 ml bottle. */
    private String medicine() throws Exception {
        String name = "Store one " + UUID.randomUUID().toString().substring(0, 8);
        String body = "{\"nameEn\":\"" + name + "\",\"formCode\":\"IT_SYRUP\",\"rxOnly\":false,"
            + "\"containsMetal\":false,\"visha\":false,\"externalOnly\":false,\"boughtUnit\":\"CARTON\","
            + "\"boughtFactor\":500,\"baseUnit\":\"ML\",\"dispensedUnit\":\"BOTTLE\",\"dispensedFactor\":100,"
            + "\"costPrice\":250,\"salePrice\":300,\"reorderLevel\":5}";
        HttpResponse<String> response = send("POST", "/api/v1/pharmacy/items", "catalogue.manage:F", null,
            "application/json", body.getBytes(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return name;
    }

    private HttpResponse<String> send(String method, String path, String grants, String stores, String contentType,
            byte[] body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, HttpRequest.BodyPublishers.ofByteArray(body))
            .header("Content-Type", contentType);
        if (grants != null) {
            request.header("X-Test-User", "keeper-it").header("X-Test-Grants", grants);
        }
        if (stores != null) {
            request.header("X-Test-Stores", stores);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String grants, String stores) throws Exception {
        return send("GET", path, grants, stores, "application/json", new byte[0]);
    }

    private HttpResponse<String> upload(String path, String grants, String stores, String... lines) throws Exception {
        String boundary = "it-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"list\"\r\n"
            + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return send("POST", path, grants, stores, "multipart/form-data; boundary=" + boundary, body.toByteArray());
    }

    private BigDecimal value(String sql, String name) {
        return jdbc.queryForList(sql, BigDecimal.class, name).stream().findFirst().orElse(null);
    }

    private BigDecimal carton(String name) {
        return value("SELECT s.carton_size FROM pharmacy.store1_item s JOIN pharmacy.item i ON i.id = s.item_id "
            + "WHERE i.name_en = ?", name);
    }

    private BigDecimal reorder(String name, String location) {
        return value("SELECT r.reorder_level FROM pharmacy.item_reorder_level r JOIN pharmacy.item i "
            + "ON i.id = r.item_id WHERE i.name_en = ? AND r.location_code = '" + location + "'", name);
    }

    @Test
    void theStore2KeeperAndAReadOnlyAdminAreRefused() throws Exception {
        String items = BASE + "/items";
        assertThat(get(items, null, null).statusCode()).isEqualTo(401);
        assertThat(get(items, "store2.view:F", "S2:FULL").statusCode()).isEqualTo(403);
        // The key without the store is not enough.
        assertThat(get(items, VIEW, "S2:FULL").statusCode()).isEqualTo(403);
        assertThat(get(items + "/1/lots", VIEW, "S2:FULL").statusCode()).isEqualTo(403);
        assertThat(get(items, "store1.view:L", "S1:VIEW").statusCode()).isEqualTo(200);
        for (String path : new String[] {CHECK, IMPORT}) {
            assertThat(upload(path, "store2.receive:F", "S2:FULL", HEADER).statusCode()).isEqualTo(403);
            assertThat(upload(path, RECEIVE, "S2:FULL", HEADER).statusCode()).isEqualTo(403);
            assertThat(upload(path, "store1.receive:L", "S1:VIEW", HEADER).statusCode()).isEqualTo(403);
            assertThat(upload(path, RECEIVE, KEEPER, HEADER).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void checksWithoutWritingThenImportsAndShowsTheStore1Items() throws Exception {
        String name = medicine();
        String[] file = {HEADER, name.toUpperCase() + ",bottle,24,10"};

        HttpResponse<String> checked = upload(CHECK, RECEIVE, KEEPER, file);
        assertThat(checked.body()).contains("\"rowsOk\":1", "\"imported\":0");
        assertThat(carton(name)).isNull();

        HttpResponse<String> imported = upload(IMPORT, RECEIVE, KEEPER, file);
        assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
        assertThat(imported.body()).contains("\"imported\":1");
        assertThat(carton(name)).isEqualByComparingTo("24");
        // 10 bottles of 100 ml. The counter's own level is untouched.
        assertThat(reorder(name, "S1")).isEqualByComparingTo("1000");
        assertThat(reorder(name, "PH")).isEqualByComparingTo("5");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event "
            + "WHERE action = 'STORE1_ITEMS_IMPORTED'", Long.class)).isPositive();

        upload(IMPORT, RECEIVE, KEEPER, HEADER, name + ",BOTTLE,12,2");
        assertThat(carton(name)).isEqualByComparingTo("12");
        assertThat(reorder(name, "S1")).isEqualByComparingTo("200");

        Long id = jdbc.queryForObject("SELECT id FROM pharmacy.item WHERE name_en = ?", Long.class, name);
        String code = jdbc.queryForObject("SELECT code FROM pharmacy.item WHERE id = ?", String.class, id);
        HttpResponse<String> list = get(BASE + "/items?q=" + code, VIEW, KEEPER);
        assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
        assertThat(list.body()).contains("\"unit\":\"BOTTLE\"", "\"cartonSize\":12", "\"low\":true",
            "\"baseUnit\":\"ML\"").doesNotContain("cost");
        HttpResponse<String> lots = get(BASE + "/items/" + id + "/lots", VIEW, KEEPER);
        assertThat(lots.statusCode()).as(lots.body()).isEqualTo(200);
        assertThat(lots.body()).contains("\"lots\":[]");
    }

    @Test
    void rejectsEachBadRowAndImportsTheRest() throws Exception {
        String name = medicine();
        String inactive = medicine();
        String twice = medicine();
        jdbc.update("UPDATE pharmacy.item SET active = false WHERE name_en = ?", inactive);

        HttpResponse<String> response = upload(IMPORT, RECEIVE, KEEPER, HEADER,
            "No such medicine,BOTTLE,24,10",
            inactive + ",BOTTLE,24,10",
            twice + ",BOTTLE,24,10",
            twice + ",BOTTLE,12,10",
            medicine() + ",KG,24,10",
            medicine() + ",BOTTLE,0,10",
            medicine() + ",BOTTLE,24,-1",
            medicine() + ",BOTTLE,,10",
            medicine() + ",ML,24,0.0001",
            name + ",BOTTLE,24,0");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).contains("\"rowsRead\":10", "\"imported\":1", "validation.unknownMedicine",
            "validation.inactiveMedicine", "validation.duplicateInFile", "validation.unitNotOfItem",
            "validation.Positive", "validation.PositiveOrZero", "validation.NotBlank", "validation.Digits");
        assertThat(carton(name)).isNotNull();
        assertThat(carton(twice)).isNull();
        assertThat(carton(inactive)).isNull();
    }

    private long id(String name) {
        return jdbc.queryForObject("SELECT id FROM pharmacy.item WHERE name_en = ?", Long.class, name);
    }

    private void receive(long item, String location, String lotNo, LocalDate expiry, String ml) {
        stock.post(new StockPosting(UUID.randomUUID().toString(), "TEST", "1", "tester", null,
            List.of(StockLine.intoLot(MovementType.RECEIPT,
                new NewLot(item, location, lotNo, expiry, LotState.AVAILABLE), new BigDecimal(ml), "ML",
                new BigDecimal("2")))));
    }

    @Test
    void showsOnlyStore1StockEarliestExpiryFirstWithTheExpiringFlag() throws Exception {
        String name = medicine();
        String elsewhere = medicine();
        upload(IMPORT, RECEIVE, KEEPER, HEADER, name + ",BOTTLE,24,10");
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Colombo"));
        receive(id(name), "S1", "LATE", today.plusYears(5), "700");
        receive(id(name), "S1", "SOON", today.plusDays(30), "400");
        receive(id(name), "PH", "COUNTER", today.plusDays(10), "900");
        receive(id(name), "S2", "OTHER", today.plusDays(10), "900");
        receive(id(elsewhere), "PH", "ONLY-PH", today.plusYears(5), "900");

        String list = get(BASE + "/items?size=100&q=" + name.replace(" ", "%20"), VIEW, KEEPER).body();
        assertThat(list).contains("\"onHand\":1100", "\"low\":false", "\"totalItems\":1");
        String lots = get(BASE + "/items/" + id(name) + "/lots", VIEW, KEEPER).body();
        assertThat(lots).doesNotContain("COUNTER", "OTHER");
        assertThat(lots.indexOf("SOON")).isPositive().isLessThan(lots.indexOf("LATE"));
        assertThat(lots.substring(lots.indexOf("SOON"), lots.indexOf("LATE"))).contains("\"expiring\":true");
        assertThat(lots.substring(lots.indexOf("LATE"))).contains("\"expiring\":false");

        assertThat(get(BASE + "/items?q=" + elsewhere.replace(" ", "%20"), VIEW, KEEPER).body())
            .contains("\"totalItems\":0");
        assertThat(get(BASE + "/items/" + id(elsewhere) + "/lots", VIEW, KEEPER).statusCode()).isEqualTo(404);
    }

    @Test
    void waitsForAMedicineBeingChangedAndUsesItsNewUnits() throws Exception {
        String name = medicine();
        long item = id(name);
        CompletableFuture<HttpResponse<String>> import1 = transaction.execute(status -> {
            jdbc.queryForList("SELECT id FROM pharmacy.item WHERE id = ? FOR UPDATE", item);
            jdbc.update("UPDATE pharmacy.item_unit_conversion SET factor_to_base = 200 "
                + "WHERE item_id = ? AND unit_code = 'BOTTLE'", item);
            CompletableFuture<HttpResponse<String>> running = CompletableFuture.supplyAsync(() -> {
                try {
                    return upload(IMPORT, RECEIVE, KEEPER, HEADER, name + ",BOTTLE,24,10");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            assertThat(running).isNotDone();
            return running;
        });

        assertThat(import1.get(20, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(reorder(name, "S1")).isEqualByComparingTo("2000");
    }

    /** Two lists naming the same items in another order would otherwise deadlock. */
    @Test
    void importsOneFileAtATime() throws Exception {
        String name = medicine();
        CompletableFuture<HttpResponse<String>> second = transaction.execute(status -> {
            jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))", rs -> null, "STORE1_ITEMS_IMPORT");
            CompletableFuture<HttpResponse<String>> running = CompletableFuture.supplyAsync(() -> {
                try {
                    return upload(IMPORT, RECEIVE, KEEPER, HEADER, name + ",BOTTLE,24,10");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            assertThat(running).isNotDone();
            return running;
        });

        assertThat(second.get(20, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(carton(name)).isEqualByComparingTo("24");
    }

    @Test
    void theDatabaseRefusesACartonOfNothing() throws Exception {
        long item = id(medicine());
        assertThatThrownBy(() -> jdbc.update("INSERT INTO pharmacy.store1_item (item_id, unit_code, carton_size) "
            + "VALUES (?, 'BOTTLE', 0)", item)).hasMessageContaining("store1_item_carton_size_positive");
    }
}
