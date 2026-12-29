package com.zettab.ahms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AHMS-21: raw materials of the manufacturing store (S2) and their CSV import, with synthetic data only. */
class RawMaterialIT extends PostgresIntegrationTest {

    private static final String BASE = "/api/v1/pharmacy/raw-materials";
    private static final String KEEPER = "store2.view:F,store2.receive:F";
    private static final String HEADER = "code,name_en,name_si,kind,base_unit,bought_unit,bundle_weight_g,"
        + "piece_weight_g,reorder_level,contains_metal,visha,external_only\n";
    private final ObjectMapper json = new ObjectMapper();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    SettingsService settings;

    @Autowired
    RawMaterialService materials;

    private final String prefix = "RMT" + UUID.randomUUID().toString().substring(0, 8).toUpperCase() + "-";

    /** Other tests expect no items. */
    @AfterEach
    void removeCreatedItems() {
        transactions.executeWithoutResult(status -> {
            String mine = "(SELECT id FROM pharmacy.item WHERE code LIKE 'RMT%')";
            jdbc.update("DELETE FROM pharmacy.raw_material WHERE item_id IN " + mine);
            jdbc.update("DELETE FROM pharmacy.item_unit_conversion WHERE item_id IN " + mine);
            jdbc.update("DELETE FROM pharmacy.item WHERE code LIKE 'RMT%'");
        });
    }

    private HttpResponse<String> send(String method, String path, String grants, String stores, String type,
            byte[] body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body))
            .header("Content-Type", type);
        if (grants != null) {
            b.header("X-Test-User", "keeper-1").header("X-Test-Grants", grants);
            if (stores != null) {
                b.header("X-Test-Stores", stores);
            }
        }
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> json(String method, String path, String body) throws Exception {
        return send(method, path, KEEPER, "S2:FULL", "application/json",
            body == null ? null : body.getBytes(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> importCsv(String query, String csv) throws Exception {
        return send("POST", BASE + "/import" + query, KEEPER, "S2:FULL", "text/csv",
            csv.getBytes(StandardCharsets.UTF_8));
    }

    private String body(String code, String unitFields) {
        return "{\"code\":\"" + prefix + code + "\",\"nameEn\":\"Test bark\",\"nameSi\":\"පොතු\",\"kind\":\"BARK\","
            + "\"containsMetal\":false,\"visha\":true,\"externalOnly\":false,\"reorderLevel\":2500,"
            + unitFields + "}";
    }

    private JsonNode create(String code, String unitFields) throws Exception {
        HttpResponse<String> response = json("POST", BASE, body(code, unitFields));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return json.readTree(response.body());
    }

    private String factor(long id, String unit) {
        return jdbc.queryForObject("SELECT trim_scale(factor_to_base)::text FROM pharmacy.item_unit_conversion "
            + "WHERE item_id = ? AND unit_code = ?", String.class, id, unit);
    }

    private int items() {
        return jdbc.queryForObject("SELECT count(*) FROM pharmacy.item WHERE code LIKE ?", Integer.class, prefix + "%");
    }

    @Test
    void createsAMaterialStoredInGramsWithItsConversions() throws Exception {
        JsonNode made = create("BARK", "\"baseUnit\":\"G\",\"boughtUnit\":\"KG\"");
        long id = made.get("id").asLong();

        assertThat(made.get("nameSi").asString()).isEqualTo("පොතු");
        assertThat(made.get("visha").asBoolean()).isTrue();
        assertThat(made.get("reorderLevel").asInt()).isEqualTo(2500);
        assertThat(factor(id, "G")).isEqualTo("1");
        assertThat(factor(id, "KG")).isEqualTo("1000");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'RAW_MATERIAL_CREATED' "
            + "AND entity_id = ?", Integer.class, String.valueOf(id))).isEqualTo(1);
        HttpResponse<String> list = json("GET", BASE + "?size=100", null);
        assertThat(list.body()).contains(prefix + "BARK");
        assertThat(json("GET", BASE + "/" + id, null).statusCode()).isEqualTo(200);
    }

    @Test
    void aBundleCarriesItsAverageWeight() throws Exception {
        JsonNode made = create("HERB", "\"baseUnit\":\"G\",\"boughtUnit\":\"BUNDLE\",\"bundleWeight\":250.5");

        assertThat(factor(made.get("id").asLong(), "BUNDLE")).isEqualTo("250.5");
        assertThat(made.get("bundleWeight").asDouble()).isEqualTo(250.5);
    }

    @Test
    void refusesUnitsThatDoNotFit() throws Exception {
        for (String units : new String[] {
                "\"baseUnit\":\"KG\",\"boughtUnit\":\"KG\"",
                "\"baseUnit\":\"G\",\"boughtUnit\":\"L\"",
                "\"baseUnit\":\"G\",\"boughtUnit\":\"BUNDLE\"",
                "\"baseUnit\":\"ML\",\"boughtUnit\":\"L\",\"pieceWeight\":5",
                "\"baseUnit\":\"G\",\"boughtUnit\":\"BUNDLE\",\"bundleWeight\":0",
                "\"baseUnit\":\"G\",\"boughtUnit\":\"BUNDLE\",\"bundleWeight\":1.2345"}) {
            assertThat(json("POST", BASE, body("BAD", units)).statusCode()).as(units).isEqualTo(400);
        }
        assertThat(items()).isZero();
    }

    @Test
    void refusesAnUnknownKindAndASecondUseOfACode() throws Exception {
        String units = "\"baseUnit\":\"G\",\"boughtUnit\":\"KG\"";
        assertThat(json("POST", BASE, body("K", units).replace("BARK", "NOT_A_KIND")).statusCode()).isEqualTo(400);
        create("TWICE", units);
        assertThat(json("POST", BASE, body("TWICE", units)).statusCode()).isEqualTo(409);
    }

    @Test
    void changesAMaterialButNeverItsCodeOrBaseUnit() throws Exception {
        JsonNode made = create("CHG", "\"baseUnit\":\"G\",\"boughtUnit\":\"BUNDLE\",\"bundleWeight\":100");
        long id = made.get("id").asLong();
        String change = body("CHG", "\"baseUnit\":\"G\",\"boughtUnit\":\"KG\",\"lockVersion\":0");

        HttpResponse<String> response = json("PUT", BASE + "/" + id, change);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(json.readTree(response.body()).get("lockVersion").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pharmacy.item_unit_conversion WHERE item_id = ? "
            + "AND unit_code = 'BUNDLE'", Integer.class, id)).isZero();
        assertThat(json("PUT", BASE + "/" + id, change).statusCode()).as("stale version").isEqualTo(409);
        String otherBase = body("CHG", "\"baseUnit\":\"ML\",\"boughtUnit\":\"L\",\"lockVersion\":1");
        assertThat(json("PUT", BASE + "/" + id, otherBase).statusCode()).isEqualTo(400);
        String otherCode = body("OTHER", "\"baseUnit\":\"G\",\"boughtUnit\":\"KG\",\"lockVersion\":1");
        assertThat(json("PUT", BASE + "/" + id, otherCode).statusCode()).isEqualTo(400);
        assertThat(json("PUT", BASE + "/999999999", change).statusCode()).isEqualTo(404);
    }

    /** A safety flag or a unit weight must not change without the audit log showing it. */
    @Test
    void theAuditLogShowsWhatAChangeTouched() throws Exception {
        long id = create("AUD", "\"baseUnit\":\"G\",\"boughtUnit\":\"BUNDLE\",\"bundleWeight\":250")
            .get("id").asLong();
        String change = body("AUD", "\"baseUnit\":\"G\",\"boughtUnit\":\"BUNDLE\",\"bundleWeight\":2500,"
            + "\"lockVersion\":0").replace("\"visha\":true", "\"visha\":false");

        assertThat(json("PUT", BASE + "/" + id, change).statusCode()).isEqualTo(200);

        var row = jdbc.queryForMap("SELECT before_hash, after_hash, details ->> 'fields' AS fields "
            + "FROM audit.audit_event WHERE action = 'RAW_MATERIAL_CHANGED' AND entity_id = ?", String.valueOf(id));
        assertThat((String) row.get("before_hash")).hasSize(64).isNotEqualTo(row.get("after_hash"));
        assertThat((String) row.get("after_hash")).hasSize(64);
        assertThat(row.get("fields")).isEqualTo("bundleWeight,visha");
    }

    @Test
    void theShelfLifeComesFromTheSettingOfTheKind() throws Exception {
        long id = create("LIFE", "\"baseUnit\":\"G\",\"boughtUnit\":\"KG\"").get("id").asLong();
        assertThat(json.readTree(json("GET", BASE + "/" + id, null).body()).get("defaultShelfLifeDays").isNull())
            .as("not set until the hospital answers Q22").isTrue();

        setShelfLife("365");
        try {
            assertThat(json.readTree(json("GET", BASE + "/" + id, null).body()).get("defaultShelfLifeDays").asInt())
                .isEqualTo(365);
        } finally {
            setShelfLife(null);
        }
    }

    /** Written directly, because the settings screen cannot empty a value again; other tests expect it unset. */
    private void setShelfLife(String value) {
        jdbc.update("UPDATE core.setting SET value = ? WHERE setting_key = 'limits.shelf_life_bark'", value);
        ReflectionTestUtils.invokeMethod(settings, "dropCacheAfterCommit");
    }

    @Test
    void onlyTheManufacturingStoreMayReadOrChange() throws Exception {
        byte[] body = body("NO", "\"baseUnit\":\"G\",\"boughtUnit\":\"KG\"").getBytes(StandardCharsets.UTF_8);
        String csv = HEADER;

        assertThat(send("GET", BASE, null, null, "application/json", null).statusCode()).isEqualTo(401);
        assertThat(send("GET", BASE, "store1.view:F", "S1:FULL", "application/json", null).statusCode()).isEqualTo(403);
        assertThat(send("GET", BASE, KEEPER, "S1:FULL", "application/json", null).statusCode()).isEqualTo(403);
        assertThat(send("POST", BASE, KEEPER, "S2:VIEW", "application/json", body).statusCode()).isEqualTo(403);
        assertThat(send("POST", BASE, "store2.view:F,store2.receive:L", "S2:FULL", "application/json", body)
            .statusCode()).isEqualTo(403);
        assertThat(send("POST", BASE + "/import", "store2.view:F", "S2:FULL", "text/csv",
            csv.getBytes(StandardCharsets.UTF_8)).statusCode()).isEqualTo(403);
        // The key alone is not enough: the store scope is checked in the service.
        assertThat(send("POST", BASE + "/import", KEEPER, "S2:VIEW", "text/csv",
            csv.getBytes(StandardCharsets.UTF_8)).statusCode()).isEqualTo(403);
        assertThat(items()).isZero();
        long id = create("SCOPE", "\"baseUnit\":\"G\",\"boughtUnit\":\"KG\"").get("id").asLong();
        assertThat(send("PUT", BASE + "/" + id, KEEPER, "S2:VIEW", "application/json", body).statusCode())
            .isEqualTo(403);
        assertThat(send("PUT", BASE + "/" + id, KEEPER, "S1:FULL", "application/json", body).statusCode())
            .isEqualTo(403);
    }

    private String goodRows() {
        return HEADER
            + prefix + "A,\"Test bark, dried\",පොතු,BARK,G,KG,,,5000,no,no,no\n"
            + prefix + "B,Test coconut,,SEEDS,G,PIECE,,400,,NO,No,no\n";
    }

    @Test
    void aDryRunReportsEveryRowAndWritesNothing() throws Exception {
        String csv = goodRows()
            + prefix + "A,Again,,BARK,G,KG,,,,no,no,no\n"
            + prefix + "C,,,NOT_A_KIND,G,KG,,,lots,maybe,no,no\n"
            + prefix + "D,Short row\n";

        HttpResponse<String> response = importCsv("", csv);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode report = json.readTree(response.body());
        assertThat(report.get("dryRun").asBoolean()).isTrue();
        assertThat(report.get("accepted").asInt()).isEqualTo(2);
        assertThat(report.get("rejected").asInt()).isEqualTo(3);
        assertThat(report.get("imported").asInt()).isZero();
        assertThat(report.get("rows").get(2).get("line").asInt()).isEqualTo(4);
        assertThat(report.get("rows").get(2).get("errors").toString()).contains("validation.Duplicate");
        assertThat(report.get("rows").get(3).get("errors").toString())
            .contains("nameEn", "kind", "reorderLevel", "containsMetal");
        assertThat(report.get("rows").get(4).get("errors").toString()).contains("validation.ColumnCount");
        assertThat(items()).isZero();
    }

    @Test
    void importsAllRowsOrNone() throws Exception {
        HttpResponse<String> mixed = importCsv("?dryRun=false", goodRows() + prefix + "C,,,BARK,G,KG,,,,no,no,no\n");
        assertThat(mixed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(mixed.body()).get("imported").asInt()).isZero();
        assertThat(items()).isZero();

        HttpResponse<String> good = importCsv("?dryRun=false", goodRows());
        assertThat(json.readTree(good.body()).get("imported").asInt()).as(good.body()).isEqualTo(2);
        assertThat(items()).isEqualTo(2);

        JsonNode again = json.readTree(importCsv("?dryRun=false", goodRows()).body());
        assertThat(again.get("rejected").asInt()).isEqualTo(2);
        assertThat(items()).isEqualTo(2);
    }

    @Test
    void refusesAFileThatIsNotTheExpectedCsv() throws Exception {
        assertThat(importCsv("", "code,name\n").statusCode()).isEqualTo(400);
        assertThat(importCsv("", "").statusCode()).isEqualTo(400);
        assertThat(importCsv("", HEADER + "a,\"b").statusCode()).isEqualTo(400);
        assertThat(send("POST", BASE + "/import", KEEPER, "S2:FULL", "text/csv", new byte[] {(byte) 0xC3, (byte) 0x28})
            .statusCode()).isEqualTo(400);
    }

    /** Two requests can both pass the check for a free code; the loser must still be told it is a conflict. */
    @Test
    void aCodeTakenBetweenTheCheckAndTheWriteIsAConflict() {
        RawMaterialRequest request = new RawMaterialRequest(prefix + "RACE", "Test bark", null, "BARK", "G", "KG",
            null, null, null, false, false, false, true, null);
        transactions.executeWithoutResult(status -> materials.insert(request, "keeper-1", "127.0.0.1"));

        assertThatThrownBy(() -> transactions.executeWithoutResult(
            status -> materials.insert(request, "keeper-1", "127.0.0.1")))
            .isInstanceOf(RawMaterialConflictException.class);
    }

    @Test
    void refusesTextTheDatabaseCannotStore() throws Exception {
        String units = "\"baseUnit\":\"G\",\"boughtUnit\":\"KG\"";
        for (String name : new String[] {"a\\u0000", "\\u3000", "\\u2003 "}) {
            HttpResponse<String> response = json("POST", BASE, body("TXT", units).replace("Test bark", name));
            assertThat(response.statusCode()).as(name).isEqualTo(400);
        }
        assertThat(json("POST", BASE, body("TXT", units).replace("පොතු", "a\\u0000")).statusCode()).isEqualTo(400);

        String rows = HEADER + prefix + "N,Bark\u0000,,BARK,G,KG,,,,no,no,no\n"
            + prefix + "\u0000,Bark,,BARK,G,KG,,,,no,no,no\n";
        for (String query : new String[] {"", "?dryRun=false"}) {
            HttpResponse<String> response = importCsv(query, rows);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            assertThat(json.readTree(response.body()).get("rejected").asInt()).isEqualTo(2);
        }
        assertThat(items()).isZero();
    }

    @Test
    void refusesAFileThatIsTooBigOrHasTooManyRows() throws Exception {
        HttpResponse<String> big = importCsv("", HEADER + "x".repeat(1_000_000));
        HttpResponse<String> many = importCsv("", HEADER + "a\n".repeat(2001));

        assertThat(big.statusCode()).isEqualTo(400);
        assertThat(big.body()).contains("validation.Size");
        assertThat(many.statusCode()).isEqualTo(400);
        assertThat(many.body()).contains("validation.Size");
    }

    @Test
    void theDatabaseRefusesANegativeOrUnreadableReorderLevel() {
        for (String level : new String[] {"-1", "NaN"}) {
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                status.setRollbackOnly();
                Long id = jdbc.queryForObject("INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, "
                    + "visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code) VALUES (?, 'x', "
                    + "false, false, false, false, 'G', 'G', 'G') RETURNING id", Long.class, prefix + "NEG");
                jdbc.update("INSERT INTO pharmacy.raw_material (item_id, kind_code, reorder_level) "
                    + "VALUES (?, 'BARK', ?::numeric)", id, level);
            })).hasMessageContaining("raw_material_reorder_level_not_negative");
        }
    }

    @Test
    void theDatabaseRefusesARawMaterialNotStoredInGramsOrMillilitres() {
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            Long id = jdbc.queryForObject("INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, visha, "
                + "external_only, bought_unit_code, base_unit_code, dispensed_unit_code) VALUES (?, 'x', false, false, "
                + "false, false, 'KG', 'KG', 'KG') RETURNING id", Long.class, prefix + "KG");
            jdbc.update("INSERT INTO pharmacy.raw_material (item_id, kind_code) VALUES (?, 'BARK')", id);
        })).hasMessageContaining("raw material is stored in G or ML");
    }
}
