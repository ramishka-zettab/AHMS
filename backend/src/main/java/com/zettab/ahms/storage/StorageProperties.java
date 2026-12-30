package com.zettab.ahms.storage;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The S3-compatible file storage, from the environment (STORAGE_*). All blank means storage is off: the app starts and
 * file actions answer 503. Partly set is a mistake and stops the start.
 *
 * @param endpoint       where the backend reaches the server
 * @param publicEndpoint where a browser reaches it; blank means the same. It is part of a link's signature
 */
@ConfigurationProperties("ahms.storage")
public record StorageProperties(String endpoint, String publicEndpoint, String bucket, String accessKey,
    String secretKey, String region) {

    public StorageProperties {
        endpoint = strip(endpoint);
        publicEndpoint = strip(publicEndpoint);
        bucket = strip(bucket);
        accessKey = strip(accessKey);
        secretKey = strip(secretKey);
        region = strip(region);
        boolean any = !(endpoint + bucket + accessKey + secretKey).isEmpty();
        if (any && (endpoint.isEmpty() || bucket.isEmpty() || accessKey.isEmpty() || secretKey.isEmpty())) {
            throw new IllegalStateException("Set all of STORAGE_ENDPOINT, STORAGE_BUCKET, STORAGE_ACCESS_KEY and "
                + "STORAGE_SECRET_KEY, or none of them");
        }
        if (publicEndpoint.isEmpty()) {
            publicEndpoint = endpoint;
        }
        if (region.isEmpty()) {
            region = "us-east-1";
        }
        if (any) {
            URI.create(endpoint);
            URI.create(publicEndpoint);
        }
    }

    public boolean configured() {
        return !endpoint.isEmpty();
    }

    /** The keys are secrets. */
    @Override
    public String toString() {
        return "StorageProperties[configured=" + configured() + "]";
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }
}
