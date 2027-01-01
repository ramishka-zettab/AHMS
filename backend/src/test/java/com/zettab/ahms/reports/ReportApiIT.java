package com.zettab.ahms.reports;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.MutableClock;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The report API with the sample report (AHMS-146). Synthetic data only. Ledger rows can never be deleted and the
 * database is shared, so this class posts its rows in a year of its own and uses a fresh user id per test.
 */
class ReportApiIT extends PostgresIntegrationTest {

    private static final String BASE = "/api/v1/reports";
    private static final String SAMPLE = BASE + "/store-stock-movements";
    private static final String S1_KEEPER = "report.view:F,store1.view:F";
    private static final String S2_KEEPER = "report.view:F,store2.view:F";
    /** 10:00 on 2041-06-20 in Colombo. */
    private static final Instant NOW = Instant.parse("2041-06-20T04:30:00Z");
    private static final String PERIOD = "range=CUSTOM&from=2041-06-20&to=2041-06-20";

    @Value("${local.server.port}")
    int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private ObjectMapper json;

    private final String user = String.valueOf(1_000_000 + (long) (Math.random() * 8_000_000));
    private final String s1Item = "RS1" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    private final String s2Item = "RS2" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();

    @BeforeEach
    void seed() {
        clock.set(NOW);
        movement("S1", s1Item, "=cmd|calc", NOW);
        movement("S2", s2Item, "B2", NOW);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private void movement(String location, String itemCode, String lotNo, Instant at) {
        long item = jdbc.queryForObject("WITH i AS (INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, "
            + "visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
            + "VALUES (?, ?, false, false, false, false, 'G', 'G', 'G') RETURNING id), "
            + "c AS (INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) "
            + "SELECT i.id, 'G', 1 FROM i) SELECT id FROM i", Long.class, itemCode, "Name of " + itemCode);
        long lot = jdbc.queryForObject("INSERT INTO pharmacy.lot (item_id, location_code, lot_no, expiry_date, state, "
            + "source_type, source_id) VALUES (?, ?, ?, DATE '2099-01-01', 'AVAILABLE', 'TEST', '1') RETURNING id",
            Long.class, item, location, lotNo);
        jdbc.update("INSERT INTO pharmacy.stock_ledger (posting_key, line_no, lot_id, movement_type, qty, ref_type, ref_id, user_id, event_at) "
            + "VALUES (gen_random_uuid()::text, 1, ?, 'RECEIPT', ?, 'TEST', '1', 'tester', ?)", lot, new BigDecimal("12.500"),
            at.atOffset(ZoneOffset.UTC));
    }

    private HttpResponse<byte[]> send(String method, String path, String grants, String stores, String body,
            String accept) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Accept", accept)
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        if (grants != null) {
            request.header("X-Test-User", user).header("X-Test-Grants", grants);
        }
        if (stores != null) {
            request.header("X-Test-Stores", stores);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        }
    }

    private HttpResponse<byte[]> get(String path, String grants, String stores) throws Exception {
        return send("GET", path, grants, stores, null, "application/json");
    }

    private HttpResponse<byte[]> export(String grants, String stores, String output, String lang) throws Exception {
        return send("POST", SAMPLE + "/exports", grants, stores, "{\"output\":\"" + output + "\",\"lang\":\"" + lang
            + "\",\"range\":\"CUSTOM\",\"from\":\"2041-06-20\",\"to\":\"2041-06-20\"}", "*/*");
    }

    private JsonNode body(HttpResponse<byte[]> response) {
        return json.readTree(response.body());
    }

    private static String pdfText(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private int auditRows(String action) {
        return jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE user_id = ? AND action = ?",
            Integer.class, user, action);
    }

    private List<Map<String, Object>> printRows() {
        return jdbc.queryForList("SELECT * FROM audit.print_log WHERE user_id = ? ORDER BY id", user);
    }

    @Test
    void signInAndTheReportKeyAreNeeded() throws Exception {
        assertThat(get(BASE + "?lang=en", null, null).statusCode()).isEqualTo(401);
        assertThat(get(BASE + "?lang=en", "store1.view:F", "S1:FULL").statusCode()).isEqualTo(403);
        assertThat(get(SAMPLE + "?lang=en&" + PERIOD, "store1.view:F", "S1:FULL").statusCode()).isEqualTo(403);
        assertThat(export("store1.view:F", "S1:FULL", "PDF", "en").statusCode()).isEqualTo(403);
    }

    @Test
    void aReportNeedsOneOfItsOwnKeysAsWell() throws Exception {
        assertThat(body(get(BASE + "?lang=en", "report.view:F", null))).isEmpty();
        assertThat(get(SAMPLE + "?lang=en&" + PERIOD, "report.view:F", "S1:FULL").statusCode()).isEqualTo(403);
        assertThat(export("report.view:F", "S1:FULL", "CSV", "en").statusCode()).isEqualTo(403);
        assertThat(auditRows("ACCESS_REFUSED")).isEqualTo(2);
        assertThat(printRows()).isEmpty();
    }

    @Test
    void theListNamesTheReportInTheAskedLanguage() throws Exception {
        for (String lang : new String[] {"en", "si", "ta"}) {
            JsonNode list = body(get(BASE + "?lang=" + lang, S1_KEEPER, "S1:FULL"));
            assertThat(list).hasSize(2);
            assertThat(list).extracting(report -> report.get("code").asString())
                .containsExactly("store-stock", "store-stock-movements");
            ReportText text = ReportText.of(ReportLanguage.of(lang));
            assertThat(list).extracting(report -> report.get("title").asString())
                .containsExactly(text.label("report.store-stock.title"),
                    text.label("report.store-stock-movements.title"));
        }
    }

    @Test
    void aKeeperSeesOnlyTheirOwnStoreOnScreenAndInEveryFile() throws Exception {
        for (String[] keeper : new String[][] {
                {S1_KEEPER, "S1:FULL", s1Item, s2Item}, {S2_KEEPER, "S2:FULL", s2Item, s1Item},
                // A crafted request: store level on both, but the view key for store 1 only.
                {S1_KEEPER, "S1:FULL,S2:FULL", s1Item, s2Item}}) {
            String screen = new String(get(SAMPLE + "?lang=en&size=100&" + PERIOD, keeper[0], keeper[1]).body(),
                StandardCharsets.UTF_8);
            String csv = new String(export(keeper[0], keeper[1], "CSV", "en").body(), StandardCharsets.UTF_8);
            String pdf = pdfText(export(keeper[0], keeper[1], "PDF", "en").body());
            for (String content : new String[] {screen, csv, pdf}) {
                assertThat(content).contains(keeper[2]).doesNotContain(keeper[3]);
            }
        }
    }

    @Test
    void aLimitedGrantOnBothStoresReadsBothAndNoStoreReadsNothing() throws Exception {
        JsonNode both = body(get(SAMPLE + "?lang=en&size=100&" + PERIOD,
            "report.view:F,store1.view:L,store2.view:L", "S1:VIEW,S2:VIEW"));
        assertThat(both.get("rows").toString()).contains(s1Item, s2Item);

        JsonNode none = body(get(SAMPLE + "?lang=en&" + PERIOD, S1_KEEPER, null));
        assertThat(none.get("rows").get("items")).isEmpty();
        assertThat(none.get("rows").get("totalItems").asInt()).isZero();
    }

    @Test
    void theScreenIsPagedAndLeavesAnAuditRowButNoPrintLog() throws Exception {
        JsonNode view = body(get(SAMPLE + "?lang=ta&size=1&" + PERIOD, S1_KEEPER, "S1:FULL"));

        assertThat(view.get("from").asString()).isEqualTo("2041-06-20");
        assertThat(view.get("columns")).hasSize(8);
        assertThat(view.get("columns").get(6).get("numeric").asBoolean()).isTrue();
        assertThat(view.get("rows").get("size").asInt()).isEqualTo(1);
        assertThat(view.get("rows").get("items").get(0).get(6).asString()).isEqualTo("12.5");
        assertThat(view.get("rows").get("items").get(0).get(0).asString()).isEqualTo("2041-06-20 10:00");
        assertThat(auditRows("REPORT_VIEWED")).isEqualTo(1);
        assertThat(printRows()).isEmpty();
    }

    @Test
    void thePeriodIsAColomboDay() throws Exception {
        String justBefore = "RSB" + s1Item.substring(3);
        movement("S1", justBefore, "B3", Instant.parse("2041-06-19T18:29:59Z"));
        String text = new String(get(SAMPLE + "?lang=en&size=100&" + PERIOD, S1_KEEPER, "S1:FULL").body(),
            StandardCharsets.UTF_8);
        assertThat(text).contains(s1Item).doesNotContain(justBefore);
    }

    @Test
    void everyExportAndPrintIsAuditedAndLoggedInThreeLanguages() throws Exception {
        List<String> outputs = new ArrayList<>();
        for (String lang : new String[] {"en", "si", "ta"}) {
            HttpResponse<byte[]> pdf = export(S1_KEEPER, "S1:FULL", "PDF", lang);
            assertThat(pdf.statusCode()).isEqualTo(200);
            assertThat(pdf.headers().firstValue("Content-Type")).contains("application/pdf");
            assertThat(pdf.headers().firstValue("Content-Disposition").orElseThrow())
                .contains("store-stock-movements_2041-06-20_2041-06-20.pdf");
            assertThat(pdfText(pdf.body())).contains(s1Item);

            String csv = new String(export(S1_KEEPER, "S1:FULL", "CSV", lang).body(), StandardCharsets.UTF_8);
            ReportText text = ReportText.of(ReportLanguage.of(lang));
            assertThat(csv).startsWith("\uFEFF" + text.label("column.time") + ",")
                .contains(s1Item, ",'=cmd|calc,", ",12.5,", text.label("movement.RECEIPT"));

            assertThat(export(S1_KEEPER, "S1:FULL", "PRINT", lang).statusCode()).isEqualTo(200);
            outputs.addAll(List.of("PDF " + lang, "CSV " + lang, "PRINT " + lang));
        }
        assertThat(printRows()).extracting(r -> r.get("output") + " " + r.get("language"))
            .containsExactlyElementsOf(outputs);
        assertThat(printRows()).allSatisfy(r -> {
            assertThat(r.get("document_code")).isEqualTo("store-stock-movements");
            assertThat((Integer) r.get("row_count")).isPositive();
        });
        assertThat(auditRows("REPORT_EXPORTED")).isEqualTo(6);
        assertThat(auditRows("REPORT_PRINTED")).isEqualTo(3);
        List<Long> audited = jdbc.queryForList(
            "SELECT id FROM audit.audit_event WHERE user_id = ? ORDER BY id", Long.class, user);
        assertThat(printRows()).extracting(r -> (Long) r.get("audit_event_id")).containsExactlyElementsOf(audited);
    }

    @Test
    void badInputIsRefused() throws Exception {
        assertThat(get(BASE + "/no-such-report?lang=en&range=LAST_7_DAYS", S1_KEEPER, "S1:FULL").statusCode())
            .isEqualTo(404);
        for (String query : new String[] {"lang=fr&range=LAST_7_DAYS", "range=LAST_7_DAYS", "lang=en",
                "lang=en&range=CUSTOM", "lang=en&range=CUSTOM&from=nonsense&to=2041-06-20",
                "lang=en&range=LAST_7_DAYS&size=0"}) {
            assertThat(get(SAMPLE + "?" + query, S1_KEEPER, "S1:FULL").statusCode()).as(query).isEqualTo(400);
        }
        assertThat(export(S1_KEEPER, "S1:FULL", "EMAIL", "en").statusCode()).isEqualTo(400);
        assertThat(printRows()).isEmpty();
    }

    @Test
    void theApiNeverAnswersInXml() throws Exception {
        HttpResponse<byte[]> response = send("GET", BASE + "?lang=en", S1_KEEPER, "S1:FULL", null, "application/xml");
        assertThat(new String(response.body(), StandardCharsets.UTF_8)).doesNotStartWith("<");
        assertThat(response.statusCode()).isGreaterThanOrEqualTo(400);   // nothing it accepts can be produced

        HttpRequest xmlBody = HttpRequest.newBuilder(URI.create("http://localhost:" + port + SAMPLE + "/exports"))
            .header("X-Test-User", user).header("X-Test-Grants", S1_KEEPER).header("Content-Type", "application/xml")
            .POST(HttpRequest.BodyPublishers.ofString("<a><output>CSV</output></a>")).build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThat(client.send(xmlBody, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(415);
        }
    }
}
