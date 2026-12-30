package com.zettab.ahms.pharmacy.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** Opening stock at the pharmacy counter (AHMS-265), with synthetic data only. */
class OpeningStockApiIT extends PostgresIntegrationTest {

    private static final String PATH = "/api/v1/pharmacy/opening-stock";
    private static final String GRANT = "inventory.receive:F";
    private static final String HEADER = "name_en,batch_no,expiry_date,quantity,unit";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReferenceDataService referenceData;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void forms() {
        if (referenceData.find("medicine_form").orElseThrow().items().stream()
                .noneMatch(i -> i.code().equals("IT_SYRUP"))) {
            referenceData.addItem("medicine_form", new NewRefItem("IT_SYRUP", new RefLabels("IT_SYRUP", null, null),
                null), "tester", null);
        }
    }

    /** A medicine bought by the carton of 12 bottles, stored in ml, given out by the 100 ml bottle at LKR 250. */
    private String medicine() throws Exception {
        String name = "Opening " + UUID.randomUUID().toString().substring(0, 8);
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
            request.header("X-Test-User", "pharmacist-it").header("X-Test-Grants", grants);
        }
        if (stores != null) {
            request.header("X-Test-Stores", stores);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> uploadAs(String path, String grants, String stores, String... lines) throws Exception {
        String boundary = "it-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"list\"\r\n"
            + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return send("POST", path, grants, stores, "multipart/form-data; boundary=" + boundary, body.toByteArray());
    }

    private HttpResponse<String> upload(String path, String... lines) throws Exception {
        // No store scope: the counter has none, so no real user has one (M05-stock).
        return uploadAs(path, GRANT, null, lines);
    }

    private long lots(String name) {
        return jdbc.queryForObject("SELECT count(*) FROM pharmacy.lot l JOIN pharmacy.item i ON i.id = l.item_id "
            + "WHERE i.name_en = ?", Long.class, name);
    }

    @Test
    void needsAFullGrantOfTheReceiveKeyAndNoStoreScope() throws Exception {
        for (String path : new String[] {PATH + "/check", PATH + "/import"}) {
            assertThat(uploadAs(path, null, null, HEADER).statusCode()).isEqualTo(401);
            assertThat(uploadAs(path, "catalogue.manage:F", null, HEADER).statusCode()).isEqualTo(403);
            assertThat(uploadAs(path, "inventory.receive:L", null, HEADER).statusCode()).isEqualTo(403);
            assertThat(uploadAs(path, GRANT, null, HEADER).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void checksWithoutWritingThenPostsThroughTheLedger() throws Exception {
        String name = medicine();
        String[] file = {HEADER, name.toUpperCase() + ",B-1,2031-05-31,3,bottle", name + ",B-2,2031-06-30,250,ML"};

        HttpResponse<String> checked = upload(PATH + "/check", file);
        assertThat(checked.statusCode()).as(checked.body()).isEqualTo(200);
        assertThat(checked.body()).contains("\"rowsOk\":2", "\"imported\":0");
        assertThat(lots(name)).isZero();

        HttpResponse<String> imported = upload(PATH + "/import", file);
        assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
        assertThat(imported.body()).contains("\"imported\":2");

        Map<String, Object> first = jdbc.queryForMap("SELECT l.location_code, l.state, l.unit_cost, b.on_hand, "
            + "s.movement_type, s.qty, s.ref_type, s.user_id FROM pharmacy.lot l "
            + "JOIN pharmacy.item i ON i.id = l.item_id JOIN pharmacy.stock_balance b ON b.lot_id = l.id "
            + "JOIN pharmacy.stock_ledger s ON s.lot_id = l.id WHERE i.name_en = ? AND l.lot_no = 'B-1'", name);
        assertThat(first).containsEntry("location_code", "PH").containsEntry("state", "AVAILABLE")
            .containsEntry("movement_type", "RECEIPT").containsEntry("ref_type", "OPENING_STOCK")
            .containsEntry("user_id", "pharmacist-it");
        // 3 bottles of 100 ml, at LKR 250 a bottle.
        assertThat((BigDecimal) first.get("on_hand")).isEqualByComparingTo("300");
        assertThat((BigDecimal) first.get("unit_cost")).isEqualByComparingTo("2.5");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event "
            + "WHERE action = 'OPENING_STOCK_IMPORTED' AND details->>'imported' = '2'", Long.class)).isPositive();

        // The same file again adds nothing.
        HttpResponse<String> again = upload(PATH + "/import", file);
        assertThat(again.body()).contains("\"rowsOk\":0", "\"imported\":0", "validation.lotExists");
        assertThat(lots(name)).isEqualTo(2);
    }

    @Test
    void rejectsEachBadRowAndImportsTheRest() throws Exception {
        String name = medicine();
        String inactive = medicine();
        jdbc.update("UPDATE pharmacy.item SET active = false WHERE name_en = ?", inactive);

        HttpResponse<String> response = upload(PATH + "/import", HEADER,
            "No such medicine,B-1,2031-05-31,3,BOTTLE",
            inactive + ",B-1,2031-05-31,3,BOTTLE",
            name + ",,2031-05-31,3,BOTTLE",
            name + ",B-2,,3,BOTTLE",
            name + ",B-3,31/05/2031,3,BOTTLE",
            name + ",B-4,2020-01-31,3,BOTTLE",
            name + ",B-5,2031-05-31,0,BOTTLE",
            name + ",B-6,2031-05-31,0.0001,ML",
            name + ",B-7,2031-05-31,3,KG",
            name + ",B-8,2031-05-31,3,BOTTLE",
            name + ",b-8,2031-05-31,4,BOTTLE",
            name + ",=B-9,2031-05-31,4,BOTTLE",
            name + ",B-10,2031-05-31,4,BOTTLE");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).contains("\"rowsRead\":13", "\"imported\":1", "validation.unknownMedicine",
            "validation.inactiveMedicine", "validation.NotBlank", "validation.dateFormat", "validation.expired",
            "validation.Positive", "validation.Digits", "validation.unitNotOfItem", "validation.duplicateBatch",
            "validation.formulaNotAllowed");
        assertThat(lots(name)).isEqualTo(1);
        assertThat(lots(inactive)).isZero();
    }

    @Test
    void aNameIsTidiedAsTheCatalogueStoresItAndAFarFutureYearIsNotADate() throws Exception {
        String name = medicine();
        String pasted = "\u00a0" + name.replace(" ", "   ") + "\u00a0";
        HttpResponse<String> response = upload(PATH + "/check", HEADER, pasted + ",B-1,2031-05-31,3,BOTTLE",
            name + ",B-2,+999999999-12-31,3,BOTTLE");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).contains("\"rowsOk\":1", "validation.dateFormat");
    }

    @Test
    void invisibleSpacesDoNotMakeABatchNumber() throws Exception {
        String name = medicine();
        assertThat(upload(PATH + "/import", HEADER, name + ",B1,2031-05-31,3,BOTTLE").body())
            .contains("\"imported\":1");
        HttpResponse<String> response = upload(PATH + "/import", HEADER,
            name + ",\u00a0,2031-05-31,3,BOTTLE", name + ",B1\u00a0,2031-05-31,3,BOTTLE");
        assertThat(response.body()).contains("\"imported\":0", "validation.NotBlank", "validation.lotExists");
        assertThat(lots(name)).isEqualTo(1);
    }

    @Test
    void anUnknownColumnStopsTheWholeFile() throws Exception {
        String name = medicine();
        HttpResponse<String> response = upload(PATH + "/import", HEADER + ",cost", name + ",B-1,2031-05-31,3,BOTTLE,9");
        assertThat(response.body()).contains("\"unknownColumns\":[\"cost\"]", "\"imported\":0");
        assertThat(lots(name)).isZero();
    }

    /** The server now accepts larger uploads for patient documents, so the import keeps its own limit. */
    @Test
    void anOversizedFileIs413() throws Exception {
        String body = "--x\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.csv\"\r\n\r\n"
            + "a".repeat(2 * 1024 * 1024 + 1) + "\r\n--x--\r\n";

        for (String path : new String[] {PATH + "/check", PATH + "/import"}) {
            assertThat(send("POST", path, GRANT, null, "multipart/form-data; boundary=x",
                body.getBytes(StandardCharsets.UTF_8)).statusCode()).as(path).isEqualTo(413);
        }
    }
}
