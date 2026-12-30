package com.zettab.ahms.storage;

import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Files in a private bucket of an S3-compatible server. It can put an object and sign a link to read one; it can never
 * delete, so its credentials need only get and put on the one bucket.
 */
@Component
@EnableConfigurationProperties(StorageProperties.class)
public class ObjectStorage {

    /** Engineering limits: a server that does not answer must not hold a request for minutes. */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);
    private static final String ATTACHMENT = "attachment";

    private final String bucket;
    private final Clock clock;
    private final S3Client client;
    private final S3Presigner presigner;

    ObjectStorage(StorageProperties properties, Clock clock) {
        this.bucket = properties.bucket();
        this.clock = clock;
        if (!properties.configured()) {
            this.client = null;
            this.presigner = null;
            return;
        }
        var credentials = StaticCredentialsProvider.create(
            AwsBasicCredentials.create(properties.accessKey(), properties.secretKey()));
        var pathStyle = S3Configuration.builder().pathStyleAccessEnabled(true).build();
        this.client = S3Client.builder()
            .endpointOverride(URI.create(properties.endpoint()))
            .region(Region.of(properties.region()))
            .credentialsProvider(credentials)
            .serviceConfiguration(pathStyle)
            .httpClientBuilder(UrlConnectionHttpClient.builder()
                .connectionTimeout(CONNECT_TIMEOUT).socketTimeout(READ_TIMEOUT))
            // The extra checksums are an AWS feature that other S3 servers do not all accept.
            .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
            .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
            .build();
        this.presigner = S3Presigner.builder()
            .endpointOverride(URI.create(properties.publicEndpoint()))
            .region(Region.of(properties.region()))
            .credentialsProvider(credentials)
            .serviceConfiguration(pathStyle)
            .build();
    }

    /** Stores the bytes as a download: a browser saves them and does not show them in our pages. */
    public void put(String key, byte[] bytes, String contentType) {
        requireConfigured();
        try {
            client.putObject(r -> r.bucket(bucket).key(key).contentType(contentType).contentDisposition(ATTACHMENT),
                RequestBody.fromBytes(bytes));
        } catch (SdkException e) {
            throw new StorageUnavailableException("File storage did not accept the file", e);
        }
    }

    /** Signed here, with no call to the server. {@code downloadName} must be plain ASCII with no personal data. */
    public PresignedLink presignGet(String key, String downloadName, Duration validFor) {
        requireConfigured();
        var expiresAt = clock.instant().plus(validFor);
        var signed = presigner.presignGetObject(r -> r.signatureDuration(validFor).getObjectRequest(
            get -> get.bucket(bucket).key(key)
                .responseContentDisposition(ATTACHMENT + "; filename=\"" + downloadName + "\"")));
        return new PresignedLink(signed.url(), expiresAt);
    }

    private void requireConfigured() {
        if (client == null) {
            throw new StorageUnavailableException("File storage is not configured", null);
        }
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
            presigner.close();
        }
    }
}
