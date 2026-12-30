package com.zettab.ahms.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.StorageAvailableCondition;
import com.zettab.ahms.support.TestStorage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** AHMS-63: the storage adapter against the real server image, and what that server refuses. */
@ExtendWith(StorageAvailableCondition.class)
class ObjectStorageIT {

    private static final byte[] BYTES = "%PDF-1.7 synthetic".getBytes(StandardCharsets.UTF_8);

    private static ObjectStorage storage;
    private static String endpoint;
    private static String key;

    @BeforeAll
    static void put() {
        endpoint = TestStorage.endpoint();
        storage = new ObjectStorage(properties(endpoint, ""), Clock.systemUTC());
        key = "it/" + UUID.randomUUID();
        storage.put(key, BYTES, "application/pdf");
    }

    private static StorageProperties properties(String internal, String external) {
        return new StorageProperties(internal, external, TestStorage.BUCKET, TestStorage.ACCESS_KEY,
            TestStorage.SECRET_KEY, "us-east-1");
    }

    private static HttpResponse<byte[]> call(String method, String url) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url))
            .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    @Test
    void aLinkReturnsTheSameBytesAsADownload() throws Exception {
        HttpResponse<byte[]> response = call("GET",
            storage.presignGet(key, "document-1.pdf", Duration.ofMinutes(1)).url().toString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(BYTES);
        assertThat(response.headers().firstValue("content-type")).contains("application/pdf");
        assertThat(response.headers().firstValue("content-disposition"))
            .contains("attachment; filename=\"document-1.pdf\"");
    }

    @Test
    void anExpiredLinkIsRefused() throws Exception {
        String url = storage.presignGet(key, "a.pdf", Duration.ofSeconds(2)).url().toString();
        assertThat(call("GET", url).statusCode()).isEqualTo(200);

        Thread.sleep(4000);

        assertThat(call("GET", url).statusCode()).isEqualTo(403);
    }

    @Test
    void aChangedLinkIsRefused() throws Exception {
        String url = storage.presignGet(key, "a.pdf", Duration.ofMinutes(1)).url().toString();

        assertThat(call("GET", url.replace("X-Amz-Expires=60", "X-Amz-Expires=6000")).statusCode()).isEqualTo(403);
        assertThat(call("GET", url.replace("a.pdf", "b.pdf")).statusCode()).isEqualTo(403);
        assertThat(call("GET", url.replace(key, key + "x")).statusCode()).isEqualTo(403);
        assertThat(call("PUT", url).statusCode()).isEqualTo(403);
    }

    @Test
    void withoutASignatureNothingIsReadListedOrWritten() throws Exception {
        String bucket = endpoint + "/" + TestStorage.BUCKET;

        assertThat(call("GET", bucket + "/" + key).statusCode()).isEqualTo(403);
        assertThat(call("GET", bucket).statusCode()).isEqualTo(403);
        assertThat(call("GET", endpoint + "/").statusCode()).isEqualTo(403);
        assertThat(call("PUT", bucket + "/other").statusCode()).isEqualTo(403);
        assertThat(call("DELETE", bucket + "/" + key).statusCode()).isEqualTo(403);
    }

    @Test
    void theLinkNamesThePublicEndpoint() {
        ObjectStorage behindProxy =
            new ObjectStorage(properties(endpoint, "https://files.example.test"), Clock.systemUTC());

        assertThat(behindProxy.presignGet(key, "a.pdf", Duration.ofMinutes(1)).url().toString())
            .startsWith("https://files.example.test/" + TestStorage.BUCKET + "/" + key);
    }

    @Test
    void anUnreachableServerIsReportedAsUnavailable() {
        ObjectStorage down = new ObjectStorage(properties("http://127.0.0.1:1", ""), Clock.systemUTC());

        assertThatThrownBy(() -> down.put("it/x", BYTES, "application/pdf"))
            .isInstanceOf(StorageUnavailableException.class);
    }
}
