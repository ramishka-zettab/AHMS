package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class AuditLogControllerIT extends PostgresIntegrationTest {

    @Value("${local.server.port}")
    int port;

    @Autowired
    AuditService audit;

    @Autowired
    AuditChainVerifier verifier;

    @Autowired
    AuditLogQueryService queries;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private static final String READER = "audit-reader";

    private HttpResponse<String> get(String path) throws Exception {
        return getAs(path, READER, "audit.view:F");
    }

    private HttpResponse<String> getAs(String path, String user, String grants) throws Exception {
        return HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("X-Test-User", user)
                .header("X-Test-Grants", grants).build(),
            HttpResponse.BodyHandlers.ofString());
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private AuditRecord record(String user, String action) {
        return audit.record(new AuditEvent(user, "dev-1", "10.1.1.1", action, "patient", "P-1", null, null,
            Map.of("k", "v")));
    }

    @Test
    void searchReturnsAPageNewestFirstWithAllColumns() throws Exception {
        String user = "http-" + UUID.randomUUID();
        record(user, "HTTP_ONE");
        record(user, "HTTP_TWO");

        HttpResponse<String> response = get("/api/v1/audit/events?userId=" + enc(user) + "&size=1&page=0");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
            .contains("\"totalItems\":2").contains("\"totalPages\":2").contains("\"size\":1")
            .contains("\"action\":\"HTTP_TWO\"").doesNotContain("HTTP_ONE")
            .contains("\"userId\":\"" + user + "\"").contains("\"deviceId\":\"dev-1\"")
            .contains("\"ipAddress\":\"10.1.1.1\"").contains("\"entity\":\"patient\"")
            .contains("\"entityId\":\"P-1\"").contains("\"beforeHash\":null").contains("\"afterHash\":null")
            .contains("\"at\":\"").contains("\"details\":");
    }

    @Test
    void searchByTextAndDateRange() throws Exception {
        String user = "http-" + UUID.randomUUID();
        record(user, "FINDABLE_ACTION");

        assertThat(get("/api/v1/audit/events?userId=" + enc(user) + "&q=findable").body())
            .contains("\"totalItems\":1");
        assertThat(get("/api/v1/audit/events?userId=" + enc(user) + "&q=nothing-like-this").body())
            .contains("\"totalItems\":0");
        assertThat(get("/api/v1/audit/events?userId=" + enc(user) + "&from=2999-01-01T00:00:00Z").body())
            .contains("\"totalItems\":0");
        assertThat(get("/api/v1/audit/events?userId=" + enc(user) + "&to=2999-01-01T00:00:00Z").body())
            .contains("\"totalItems\":1");
    }

    @Test
    void detailReturnsOneEntryAndUnknownIdIs404() throws Exception {
        String user = "http-" + UUID.randomUUID();
        AuditRecord saved = record(user, "DETAIL_ME");

        HttpResponse<String> found = get("/api/v1/audit/events/" + saved.id());
        assertThat(found.statusCode()).isEqualTo(200);
        assertThat(found.body()).contains("\"id\":" + saved.id()).contains("\"action\":\"DETAIL_ME\"")
            .contains("\"deviceId\":\"dev-1\"");

        HttpResponse<String> missing = get("/api/v1/audit/events/-1");
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.body()).contains("\"code\":\"NOT_FOUND\"");
    }

    @Test
    void fromAfterToIsA400WithTheSingleErrorShape() throws Exception {
        HttpResponse<String> response =
            get("/api/v1/audit/events?from=2026-02-01T00:00:00Z&to=2026-01-01T00:00:00Z");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("\"code\":\"VALIDATION_FAILED\"").contains("\"field\":\"to\"");
    }

    @Test
    void tooLongTextIsA400() throws Exception {
        HttpResponse<String> response = get("/api/v1/audit/events?q=" + "x".repeat(101));
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("\"code\":\"VALIDATION_FAILED\"").contains("\"field\":\"q\"");
    }

    @Test
    void exportIsCsvAttachmentAndLeavesAnAuditRow() throws Exception {
        String user = "http-" + UUID.randomUUID();
        record(user, "CSV_ROW");

        HttpResponse<String> response = get("/api/v1/audit/events/export?userId=" + enc(user));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/csv");
        assertThat(response.headers().firstValue("Content-Disposition").orElseThrow())
            .isEqualTo("attachment; filename=\"audit-log.csv\"");
        String[] lines = response.body().split("\r\n");
        assertThat(lines[0]).startsWith("id,at,user_id,");
        assertThat(lines).hasSize(2);
        assertThat(lines[1]).contains("CSV_ROW").contains(user);

        AuditLogEntry exportRow = queries.search(
            new AuditLogFilter(READER, null, null, "AUDIT_LOG_EXPORTED"),
            new PageQuery(0, 100)).items().stream().filter(e -> e.details().contains(user)).findFirst()
            .orElseThrow();
        assertThat(exportRow.userId()).isEqualTo(READER);   // the signed-in user, not "unauthenticated"
        assertThat(exportRow.entity()).isEqualTo("audit_event");
        assertThat(exportRow.ipAddress()).isNotBlank();
    }

    @Test
    void signedInUserWithoutAuditViewIs403AndTheRefusalIsAudited() throws Exception {
        String user = "no-audit-" + UUID.randomUUID();

        HttpResponse<String> response = getAs("/api/v1/audit/events", user, "patient.view:F");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("\"code\":\"FORBIDDEN\"");
        AuditLogEntry refusal = queries.search(new AuditLogFilter(user, null, null, "ACCESS_REFUSED"),
            new PageQuery(0, 10)).items().stream().findFirst().orElseThrow();
        assertThat(refusal.details()).contains("MISSING_PERMISSION").contains("audit.view");
    }

    @Test
    void exportWithInvalidFilterIs400AndLeavesNoAuditRow() throws Exception {
        long before = queries.search(new AuditLogFilter(null, null, null, "AUDIT_LOG_EXPORTED"),
            new PageQuery(0, 1)).totalItems();
        HttpResponse<String> response =
            get("/api/v1/audit/events/export?from=2026-02-01T00:00:00Z&to=2026-01-01T00:00:00Z");
        assertThat(response.statusCode()).isEqualTo(400);
        long after = queries.search(new AuditLogFilter(null, null, null, "AUDIT_LOG_EXPORTED"),
            new PageQuery(0, 1)).totalItems();
        assertThat(after).isEqualTo(before);
    }

    @Test
    void chainStatusIsIntactOverHttp() throws Exception {
        record("http-chain", "CHAIN_OK");
        HttpResponse<String> response = get("/api/v1/audit/chain-status");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"intact\":true").contains("\"rowsChecked\":")
            .contains("\"firstBrokenId\":null");
    }

    @Test
    void chainStatusReportsTheTamperedRow() {
        tx.executeWithoutResult(status -> {
            record("http-chain", "BEFORE_FORGERY");
            String last = jdbc.queryForObject("SELECT hash FROM audit.audit_event ORDER BY id DESC LIMIT 1",
                String.class);
            long forgedId = jdbc.queryForObject(
                "INSERT INTO audit.audit_event (at, user_id, action, entity, prev_hash, hash) "
                    + "VALUES (now(), 'forger', 'FORGED', 'patient', ?, ?) RETURNING id",
                Long.class, last, "f".repeat(64));

            AuditChainResult result = verifier.verify();

            assertThat(result.intact()).isFalse();
            assertThat(result.firstBrokenId()).isEqualTo(forgedId);
            status.setRollbackOnly();
        });
    }
}
