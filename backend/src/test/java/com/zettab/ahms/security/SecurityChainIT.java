package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;

/** The security chain: what is open, what needs a signed-in user, and the shape of 401. */
class SecurityChainIT extends PostgresIntegrationTest {

    @Value("${local.server.port}")
    int port;

    @Autowired
    ApplicationContext context;

    private HttpResponse<String> get(String path, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void healthIsOpenWithoutSignIn() throws Exception {
        assertThat(get("/actuator/health").statusCode()).isEqualTo(200);
    }

    @Test
    void openApiIsOpenWithoutSignIn() throws Exception {
        assertThat(get("/v3/api-docs").statusCode()).isEqualTo(200);
    }

    @Test
    void apiPathWithoutSignInIs401InApiErrorShape() throws Exception {
        HttpResponse<String> response = get("/api/v1/nothing-here");
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body())
            .contains("\"code\":\"UNAUTHORIZED\"")
            .contains("\"messageKey\":\"error.http.401\"")
            .contains("\"fieldErrors\":[]")
            .contains("\"traceId\":\"" + response.headers().firstValue("X-Trace-Id").orElseThrow() + "\"");
    }

    @Test
    void signedInUnknownApiPathKeepsThe404Shape() throws Exception {
        HttpResponse<String> response = get("/api/v1/nothing-here", "X-Test-User", "u1");
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("\"code\":\"NOT_FOUND\"");
    }

    @Test
    void noGeneratedPasswordOrBasicAuth() throws Exception {
        String basic = Base64.getEncoder().encodeToString("user:secret".getBytes());
        HttpResponse<String> response = get("/api/v1/nothing-here", "Authorization", "Basic " + basic);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
    }

    @Test
    void noDefaultUserWithAGeneratedPasswordExists() {
        assertThat(context.getBeansOfType(UserDetailsService.class)).isEmpty();
    }
}
