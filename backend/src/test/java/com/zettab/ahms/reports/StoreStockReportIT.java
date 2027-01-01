package com.zettab.ahms.reports;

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
import java.time.ZoneOffset;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** The current stock report of the stores (AHMS-150): scope on screen, PDF, CSV and print. Synthetic data only. */
class StoreStockReportIT extends PostgresIntegrationTest {

    private static final String BASE = "/api/v1/reports";
    private static final String REPORT = BASE + "/store-stock";
    private static final String S1_KEEPER = "report.view:F,store1.view:F";
    private static final String S2_KEEPER = "report.view:F,store2.view:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    private JdbcTemplate jdbc;

    private final String user = "stock-report-" + UUID.randomUUID();
    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Colombo"));
    /** Codes sort first so the rows are on the first page however much other tests leave behind. */
    private final String s1Item = code("A1");
    private final String s2Item = code("A2");

    private static String code(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    }

    @BeforeEach
    void seed() {
        stockOf("S1", s1Item, today.minusDays(1));
        stockOf("S2", s2Item, today.plusYears(5));
    }

    /** One batch of 12.5 g, with a reorder level above it. The name starts with "!" so it sorts first. */
    private void stockOf(String location, String itemCode, LocalDate expiry) {
        long item = jdbc.queryForObject("WITH i AS (INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, "
            + "visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
            + "VALUES (?, ?, false, false, false, false, 'G', 'G', 'G') RETURNING id), "
            + "c AS (INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) "
            + "SELECT i.id, 'G', 1 FROM i) SELECT id FROM i", Long.class, itemCode, "! " + itemCode);
        long lot = jdbc.queryForObject("INSERT INTO pharmacy.lot (item_id, location_code, lot_no, expiry_date, state, "
            + "source_type, source_id) VALUES (?, ?, ?, ?, 'AVAILABLE', 'TEST', '1') RETURNING id", Long.class, item,
            location, "B-" + itemCode, expiry);
        jdbc.update("INSERT INTO pharmacy.stock_ledger (posting_key, line_no, lot_id, movement_type, qty, ref_type, "
            + "ref_id, user_id, event_at) VALUES (gen_random_uuid()::text, 1, ?, 'RECEIPT', ?, 'TEST', '1', "
            + "'tester', ?)", lot, new BigDecimal("12.500"), OffsetDateTime.now(ZoneOffset.UTC));
        jdbc.update("INSERT INTO pharmacy.item_reorder_level (item_id, location_code, reorder_level) "
            + "VALUES (?, ?, 20)", item, location);
    }

    @Test
    void aKeeperSeesOnlyTheirOwnStoreOnScreen() throws Exception {
        String mine = text(get(REPORT + "?lang=en&size=100", S1_KEEPER, "S1:FULL"));
        assertThat(mine).contains(s1Item, "Expired, Low").doesNotContain(s2Item);

        String other = text(get(REPORT + "?lang=en&size=100", S2_KEEPER, "S2:FULL"));
        assertThat(other).contains(s2Item).doesNotContain(s1Item);

        // The Store 1 key without the store, and the store without the key, show nothing of Store 1.
        assertThat(text(get(REPORT + "?lang=en&size=100", S1_KEEPER, "S2:FULL"))).doesNotContain(s1Item, s2Item);
        assertThat(get(REPORT + "?lang=en", "report.view:F", "S1:FULL").statusCode()).isEqualTo(403);
    }

    @Test
    void exportsAndPrintsUseTheSameFilter() throws Exception {
        HttpResponse<byte[]> csv = export(S2_KEEPER, "S2:FULL", "CSV", "en");
        assertThat(csv.statusCode()).isEqualTo(200);
        assertThat(text(csv)).contains(s2Item).doesNotContain(s1Item);

        for (String output : new String[] {"PDF", "PRINT"}) {
            HttpResponse<byte[]> pdf = export(S2_KEEPER, "S2:FULL", output, "en");
            assertThat(pdf.statusCode()).as(output).isEqualTo(200);
            try (PDDocument doc = Loader.loadPDF(pdf.body())) {
                assertThat(new PDFTextStripper().getText(doc)).contains("As of " + today, s2Item)
                    .doesNotContain(s1Item);
            }
        }
        for (String lang : new String[] {"si", "ta"}) {
            assertThat(export(S1_KEEPER, "S1:FULL", "PDF", lang).statusCode()).as(lang).isEqualTo(200);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE user_id = ? "
            + "AND action = 'REPORT_PRINTED'", Integer.class, user)).isEqualTo(1);
    }

    @Test
    void itIsAsOfTodayAndSaysSoInTheList() throws Exception {
        String view = text(get(REPORT + "?lang=en&range=LAST_90_DAYS", S1_KEEPER, "S1:FULL"));
        assertThat(view).contains("\"from\":\"" + today + "\"", "\"to\":\"" + today + "\"");
        assertThat(text(get(BASE + "?lang=en", S1_KEEPER, "S1:FULL")))
            .contains("{\"code\":\"store-stock\",\"title\":\"Store stock\",\"snapshot\":true}");
    }

    private static String text(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    private HttpResponse<byte[]> get(String path, String grants, String stores) throws Exception {
        return send("GET", path, grants, stores, null);
    }

    private HttpResponse<byte[]> export(String grants, String stores, String output, String lang) throws Exception {
        return send("POST", REPORT + "/exports", grants, stores,
            "{\"output\":\"" + output + "\",\"lang\":\"" + lang + "\"}");
    }

    private HttpResponse<byte[]> send(String method, String path, String grants, String stores, String body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json")
            .header("X-Test-User", user)
            .header("X-Test-Grants", grants)
            .header("X-Test-Stores", stores);
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        }
    }
}
