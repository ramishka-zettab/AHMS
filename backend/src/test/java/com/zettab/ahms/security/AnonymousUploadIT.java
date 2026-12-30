package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * AHMS-63: a public endpoint must not parse a multipart body, or anyone could make the server hold an upload in memory.
 * The limit is lowered so that a parsed request shows itself as 413.
 */
@TestPropertySource(properties = {"spring.servlet.multipart.max-file-size=1KB",
    "spring.servlet.multipart.max-request-size=1KB",
    // This class has a context of its own: keep its pool small and close it, or later tests run out of connections.
    "spring.datasource.hikari.maximum-pool-size=2", "spring.datasource.hikari.minimum-idle=0"})
@DirtiesContext
class AnonymousUploadIT extends PostgresIntegrationTest {

    @LocalServerPort
    int port;

    @Test
    void aMultipartRequestToAPublicEndpointIsNotParsed() throws IOException, InterruptedException {
        String body = "--x\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.bin\"\r\n\r\n"
            + "a".repeat(4096) + "\r\n--x--\r\n";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
            .header("Content-Type", "multipart/form-data; boundary=x")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();

        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThat(client.send(request, BodyHandlers.ofString()).statusCode()).isEqualTo(415);
        }
    }
}
