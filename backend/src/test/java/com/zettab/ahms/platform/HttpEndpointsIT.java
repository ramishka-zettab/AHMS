package com.zettab.ahms.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

class HttpEndpointsIT extends PostgresIntegrationTest {

    @Value("${local.server.port}")
    int port;

    private HttpResponse<String> get(String path) throws Exception {
        return HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("X-Test-User", "u1")
                .build(),
            HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void healthIsUpAndHidesDetails() throws Exception {
        HttpResponse<String> response = get("/actuator/health");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"").doesNotContain("jdbc").doesNotContain("postgres");
    }

    @Test
    void onlyHealthIsExposed() throws Exception {
        assertThat(get("/actuator/env").statusCode()).isEqualTo(404);
        assertThat(get("/actuator/beans").statusCode()).isEqualTo(404);
    }

    @Test
    void openApiDocumentIsServed() throws Exception {
        HttpResponse<String> response = get("/v3/api-docs");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"openapi\"");
    }

    @Test
    void unknownApiPathsUseTheSingleErrorShape() throws Exception {
        HttpResponse<String> response = get("/api/v1/nothing-here");
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body())
            .contains("\"code\":\"NOT_FOUND\"")
            .contains("\"messageKey\":\"error.http.404\"")
            .contains("\"fieldErrors\":[]")
            .contains("\"traceId\":\"" + response.headers().firstValue("X-Trace-Id").orElseThrow() + "\"");
    }
}
