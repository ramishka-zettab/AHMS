package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

class DeviceControllerIT extends PostgresIntegrationTest {

    private static final String ADMIN = "settings.edit:F";

    @Value("${local.server.port}")
    int port;

    private HttpResponse<String> send(String method, String path, String body, String user, String grants)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json");
        if (user != null) {
            builder.header("X-Test-User", user);
        }
        if (grants != null) {
            builder.header("X-Test-Grants", grants);
        }
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String unique() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private static String body(String name, String department, boolean wardMain) {
        return "{\"shortName\":\"" + name + "\",\"department\":\"" + department + "\",\"wardMain\":" + wardMain + "}";
    }

    private static long idOf(String json) {
        Matcher m = Pattern.compile("\"id\":(\\d+)").matcher(json);
        assertThat(m.find()).isTrue();
        return Long.parseLong(m.group(1));
    }

    @Test
    void registerReturns201WithTheCredentialAndTheListNeverShowsIt() throws Exception {
        String name = unique();
        HttpResponse<String> created = send("POST", "/api/v1/devices", body(name, "Reception", false), "admin-1", ADMIN);

        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.body()).contains("\"credential\":\"").contains("\"shortName\":\"" + name + "\"")
            .contains("\"status\":\"ACTIVE\"").contains("\"registeredBy\":\"admin-1\"");
        String credential = created.body().replaceAll(".*\"credential\":\"([^\"]+)\".*", "$1");

        HttpResponse<String> list = send("GET", "/api/v1/devices", null, "admin-1", ADMIN);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).contains("\"shortName\":\"" + name + "\"").contains("\"department\":\"Reception\"")
            .contains("\"lastUploadAt\":null").contains("\"warning\":\"NONE\"")
            .doesNotContain(credential).doesNotContain("credential").doesNotContain("Hash");
    }

    @Test
    void revokeReturns204AndTheListShowsRevoked() throws Exception {
        HttpResponse<String> created =
            send("POST", "/api/v1/devices", body(unique(), "Pharmacy", false), "admin-1", ADMIN);
        long id = idOf(created.body());

        HttpResponse<String> revoked = send("POST", "/api/v1/devices/" + id + "/revoke", null, "admin-2", ADMIN);
        assertThat(revoked.statusCode()).isEqualTo(204);
        assertThat(send("GET", "/api/v1/devices", null, "admin-1", ADMIN).body())
            .contains("\"status\":\"REVOKED\"").contains("\"revokedBy\":\"admin-2\"");

        assertThat(send("POST", "/api/v1/devices/" + id + "/revoke", null, "admin-2", ADMIN).statusCode())
            .isEqualTo(409);
        assertThat(send("POST", "/api/v1/devices/-1/revoke", null, "admin-2", ADMIN).statusCode()).isEqualTo(404);
    }

    @Test
    void duplicateNameIs409AndBadInputIs400WithTheStandardShape() throws Exception {
        String name = unique();
        send("POST", "/api/v1/devices", body(name, "Reception", false), "admin-1", ADMIN);

        HttpResponse<String> duplicate =
            send("POST", "/api/v1/devices", body(name, "Reception", false), "admin-1", ADMIN);
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(duplicate.body()).contains("\"code\":\"CONFLICT\"");

        HttpResponse<String> bad = send("POST", "/api/v1/devices", body("not valid", "Reception", false), "admin-1", ADMIN);
        assertThat(bad.statusCode()).isEqualTo(400);
        assertThat(bad.body()).contains("\"code\":\"VALIDATION_FAILED\"").contains("\"field\":\"shortName\"");
    }

    @Test
    void withoutSettingsEditEveryEndpointIsRefused() throws Exception {
        String other = "sync.status.view:F";
        assertThat(send("GET", "/api/v1/devices", null, "nurse-1", other).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/api/v1/devices", body(unique(), "Reception", false), "nurse-1", other).statusCode())
            .isEqualTo(403);
        assertThat(send("POST", "/api/v1/devices/1/revoke", null, "nurse-1", other).statusCode()).isEqualTo(403);
    }

    @Test
    void withoutSignInEveryEndpointIsRefused() throws Exception {
        assertThat(send("GET", "/api/v1/devices", null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/api/v1/devices", body(unique(), "Reception", false), null, null).statusCode())
            .isEqualTo(401);
    }
}
