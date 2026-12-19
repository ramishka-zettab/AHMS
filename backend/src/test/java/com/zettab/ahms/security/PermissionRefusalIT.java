package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import com.zettab.ahms.support.ProbeController;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Permission checks, the 403 body and the refusal audit row, against the test-only probe endpoints. This is the
 * pattern in docs/testing/negative-test-template.md.
 */
class PermissionRefusalIT extends PostgresIntegrationTest {

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    private HttpResponse<String> get(String path, String user, String grants) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("X-Test-User", user);
        if (grants != null) {
            request.header("X-Test-Grants", grants);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String newUser() {
        return "probe-" + UUID.randomUUID();
    }

    private List<String> refusalDetails(String user) {
        return jdbc.queryForList(
            "SELECT details::text FROM audit.audit_event WHERE action = 'ACCESS_REFUSED' AND entity = 'api' "
                + "AND user_id = ?", String.class, user);
    }

    @Test
    void holderOfThePermissionGets200() throws Exception {
        HttpResponse<String> response = get("/api/v1/probe/dispense", newUser(), "pharmacy.dispense:F");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("ok");
    }

    @Test
    void missingPermissionIs403WithApiErrorShape() throws Exception {
        HttpResponse<String> response = get("/api/v1/probe/dispense", newUser(), "patient.view:F");
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body())
            .contains("\"code\":\"FORBIDDEN\"")
            .contains("\"messageKey\":\"error.http.403\"")
            .contains("\"fieldErrors\":[]")
            .contains("\"traceId\":\"" + response.headers().firstValue("X-Trace-Id").orElseThrow() + "\"");
    }

    @Test
    void missingPermissionWritesAnAuditRow() throws Exception {
        String user = newUser();
        get("/api/v1/probe/dispense?patient=Jane", user, "patient.view:F");

        List<String> rows = refusalDetails(user);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
            .contains("MISSING_PERMISSION").contains("pharmacy.dispense")
            .contains("/api/v1/probe/dispense").contains("GET")
            .doesNotContain("Jane").doesNotContain("?");
    }

    @Test
    void outsideScopeIs403AndAuditedAsOutsideScope() throws Exception {
        String user = newUser();
        HttpResponse<String> response = get("/api/v1/probe/outside-scope", user, "pharmacy.dispense:F");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("\"code\":\"FORBIDDEN\"");
        List<String> rows = refusalDetails(user);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).contains("OUTSIDE_SCOPE").doesNotContain("MISSING_PERMISSION");
    }

    @Test
    void userWithNoGrantsIsRefused() throws Exception {
        String user = newUser();
        assertThat(get("/api/v1/probe/dispense", user, null).statusCode()).isEqualTo(403);
        assertThat(refusalDetails(user)).hasSize(1);
    }

    @Test
    void refusalAuditRowSurvivesARolledBackRequestTransaction() throws Exception {
        String user = newUser();
        HttpResponse<String> response = get("/api/v1/probe/outside-scope-in-transaction", user, "pharmacy.dispense:F");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.app_user WHERE username = ?", Integer.class,
            ProbeController.ROLLBACK_MARKER_USER)).isZero();
        assertThat(refusalDetails(user)).hasSize(1);
    }
}
