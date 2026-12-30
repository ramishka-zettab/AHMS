package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

class UploadPolicyIT extends PostgresIntegrationTest {

    @Value("${local.server.port}")
    int port;

    @Autowired
    RecoveryKeys recoveryKeys;

    private HttpResponse<String> get(String user) throws Exception {
        HttpRequest.Builder builder =
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/sync/upload-policy"));
        if (user != null) {
            builder.header("X-Test-User", user);
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void anySignedInUserReadsTheHoursAndThePublicKeyAndNothingElse() throws Exception {
        HttpResponse<String> response = get("nurse-1");

        assertThat(response.statusCode()).isEqualTo(200);
        RecoveryKeys.PublicKeyInfo key = recoveryKeys.current().orElseThrow();
        assertThat(response.body()).isEqualTo("{\"warnAfterHours\":4,\"reviewAfterHours\":24,\"recoveryKey\":{\"id\":\""
            + key.id() + "\",\"publicKey\":\"" + key.publicKey() + "\"}}");
    }

    @Test
    void anonymousCallersAreRefused() throws Exception {
        assertThat(get(null).statusCode()).isEqualTo(401);
    }
}
