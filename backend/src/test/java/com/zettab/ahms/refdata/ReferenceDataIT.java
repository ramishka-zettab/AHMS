package com.zettab.ahms.refdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** AHMS-152: schema rules, seed, read API (cached, ETag) and admin API (settings.edit, no delete). */
class ReferenceDataIT extends PostgresIntegrationTest {

    private static final String ADMIN_GRANTS = "settings.edit:F";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReferenceDataService service;

    private HttpResponse<String> send(String method, String path, String user, String grants, String body, String... extra)
            throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .header("X-Test-User", user).header("X-Test-Grants", grants).header("Content-Type", "application/json");
        for (int i = 0; i < extra.length; i += 2) {
            b.header(extra[i], extra[i + 1]);
        }
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String newList() {
        String key = "test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.update("INSERT INTO core.ref_list (list_key, name) VALUES (?, ?)", key, "Test list");
        service.reload();
        return key;
    }

    @Test
    void seedHasTheListsFormsNeedAndEveryItemHasAnEnglishLabel() {
        List<String> keys = jdbc.queryForList("SELECT list_key FROM core.ref_list", String.class);
        assertThat(keys).contains("title", "gender", "relationship", "payment_method", "appointment_cancel_reason",
            "user_disable_reason", "stock_write_off_reason", "stock_return_reason", "round_missed_reason",
            "count_difference_reason", "qc_reject_reason");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.ref_item WHERE btrim(label_en) = ''", Integer.class))
            .isZero();
    }

    @Test
    void anItemCodeCannotChangeAndAnItemCannotBeDeleted() {
        assertThatThrownBy(() -> jdbc.update("UPDATE core.ref_item SET code = 'ZZ' WHERE code = 'MR'"))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM core.ref_item WHERE code = 'MR'"))
            .isInstanceOf(DataAccessException.class);
    }

    @Test
    void codeFormatAndDuplicatesAreRejectedByTheDatabase() {
        String key = newList();
        assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO core.ref_item (list_id, code, label_en) SELECT id, 'bad code', 'x' FROM core.ref_list WHERE list_key = ?", key))
            .isInstanceOf(DataAccessException.class);
        jdbc.update("INSERT INTO core.ref_item (list_id, code, label_en) SELECT id, 'ONE', 'One' FROM core.ref_list WHERE list_key = ?", key);
        assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO core.ref_item (list_id, code, label_en) SELECT id, 'ONE', 'Again' FROM core.ref_list WHERE list_key = ?", key))
            .isInstanceOf(DataAccessException.class);
    }

    @Test
    void anySignedInUserReadsActiveItemsOnlyAndAnonymousIsRefused() throws Exception {
        String key = newList();
        jdbc.update("INSERT INTO core.ref_item (list_id, code, label_en) SELECT id, 'ON', 'On' FROM core.ref_list WHERE list_key = ?", key);
        jdbc.update("INSERT INTO core.ref_item (list_id, code, label_en, active) SELECT id, 'OFF', 'Off', false FROM core.ref_list WHERE list_key = ?", key);
        service.reload();
        HttpResponse<String> one = send("GET", "/api/v1/reference-data/" + key, "nurse-1", "patient.view:F", null);
        assertThat(one.statusCode()).isEqualTo(200);
        assertThat(one.body()).contains("\"code\":\"ON\"").doesNotContain("OFF");
        assertThat(send("GET", "/api/v1/reference-data/no_such_list", "nurse-1", "x.y:F", null).statusCode()).isEqualTo(404);
        HttpResponse<String> all = send("GET", "/api/v1/reference-data", "nurse-1", "patient.view:F", null);
        assertThat(all.statusCode()).isEqualTo(200);
        assertThat(all.body()).contains("\"key\":\"title\"").doesNotContain("\"active\":false");
        HttpResponse<String> anonymous = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/reference-data")).build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(anonymous.statusCode()).isEqualTo(401);
    }

    @Test
    void sameVersionGivesNotModified() throws Exception {
        HttpResponse<String> first = send("GET", "/api/v1/reference-data", "u1", "a.b:F", null);
        String etag = first.headers().firstValue("ETag").orElseThrow();
        HttpResponse<String> second = send("GET", "/api/v1/reference-data", "u1", "a.b:F", null, "If-None-Match", etag);
        assertThat(second.statusCode()).isEqualTo(304);
        assertThat(second.body()).isEmpty();
    }

    @Test
    void adminAddsRenamesAndDeactivatesAnItemAndReadersSeeTheChange() throws Exception {
        String key = newList();
        HttpResponse<String> added = send("POST", "/api/v1/admin/reference-data/" + key + "/items", "admin-1", ADMIN_GRANTS,
            "{\"code\":\"FIRST\",\"labels\":{\"en\":\"First\",\"si\":\"\",\"ta\":null}}");
        assertThat(added.statusCode()).isEqualTo(201);
        assertThat(send("GET", "/api/v1/reference-data/" + key, "u1", "a.b:F", null).body()).contains("\"code\":\"FIRST\"");

        HttpResponse<String> renamed = send("PUT", "/api/v1/admin/reference-data/" + key + "/items/FIRST", "admin-1", ADMIN_GRANTS,
            "{\"labels\":{\"en\":\"First one\",\"si\":\"පළමු\",\"ta\":\"முதல்\"},\"sortOrder\":5,\"active\":true}");
        assertThat(renamed.statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/reference-data/" + key, "u1", "a.b:F", null).body())
            .contains("First one").contains("පළමු").contains("முதல்");

        send("PUT", "/api/v1/admin/reference-data/" + key + "/items/FIRST", "admin-1", ADMIN_GRANTS,
            "{\"labels\":{\"en\":\"First one\"},\"sortOrder\":5,\"active\":false}");
        assertThat(send("GET", "/api/v1/reference-data/" + key, "u1", "a.b:F", null).body()).doesNotContain("FIRST");
        assertThat(send("GET", "/api/v1/admin/reference-data/" + key, "admin-1", ADMIN_GRANTS, null).body())
            .contains("FIRST").contains("\"active\":false");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE entity = 'ref_item' AND entity_id = ?",
            Integer.class, key + "/FIRST")).isEqualTo(3);
    }

    @Test
    void aLongestPossibleListKeyAndCodeStillFitTheAuditColumn() throws Exception {
        String key = "k".repeat(50);
        jdbc.update("INSERT INTO core.ref_list (list_key, name) VALUES (?, ?)", key, "Long");
        service.reload();
        String code = "C".repeat(49);
        assertThat(send("POST", "/api/v1/admin/reference-data/" + key + "/items", "a", ADMIN_GRANTS,
            "{\"code\":\"" + code + "\",\"labels\":{\"en\":\"Long\"}}").statusCode()).isEqualTo(201);
        assertThat(send("POST", "/api/v1/admin/reference-data/" + key + "/items", "a", ADMIN_GRANTS,
            "{\"code\":\"" + code + "X\",\"labels\":{\"en\":\"Long\"}}").statusCode()).isEqualTo(400);
    }

    @Test
    void adminApiNeedsSettingsEditAndValidatesInput() throws Exception {
        String key = newList();
        assertThat(send("GET", "/api/v1/admin/reference-data", "u1", "patient.view:F", null).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/api/v1/admin/reference-data/" + key + "/items", "u1", "patient.view:F",
            "{\"code\":\"X\",\"labels\":{\"en\":\"X\"}}").statusCode()).isEqualTo(403);
        String path = "/api/v1/admin/reference-data/" + key + "/items";
        assertThat(send("POST", path, "a", ADMIN_GRANTS, "{\"code\":\"lower\",\"labels\":{\"en\":\"X\"}}").statusCode()).isEqualTo(400);
        assertThat(send("POST", path, "a", ADMIN_GRANTS, "{\"code\":\"OK\",\"labels\":{\"en\":\" \"}}").statusCode()).isEqualTo(400);
        assertThat(send("POST", path, "a", ADMIN_GRANTS, "{\"code\":\"OK\",\"labels\":{\"en\":\"Ok\"}}").statusCode()).isEqualTo(201);
        assertThat(send("POST", path, "a", ADMIN_GRANTS, "{\"code\":\"OK\",\"labels\":{\"en\":\"Ok\"}}").statusCode()).isEqualTo(409);
        assertThat(send("POST", "/api/v1/admin/reference-data/nope/items", "a", ADMIN_GRANTS,
            "{\"code\":\"OK\",\"labels\":{\"en\":\"Ok\"}}").statusCode()).isEqualTo(404);
        assertThat(send("PUT", path + "/MISSING", "a", ADMIN_GRANTS,
            "{\"labels\":{\"en\":\"Ok\"},\"sortOrder\":1,\"active\":true}").statusCode()).isEqualTo(404);
        assertThat(send("DELETE", path + "/OK", "a", ADMIN_GRANTS, null).statusCode()).isEqualTo(405);
    }
}
