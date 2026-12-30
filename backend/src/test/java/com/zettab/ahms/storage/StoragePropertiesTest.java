package com.zettab.ahms.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class StoragePropertiesTest {

    @Test
    void allBlankMeansStorageIsOff() {
        StorageProperties off = new StorageProperties("", "", "", "", "", "");
        ObjectStorage storage = new ObjectStorage(off, Clock.systemUTC());

        assertThat(off.configured()).isFalse();
        assertThatThrownBy(() -> storage.put("k", new byte[1], "application/pdf"))
            .isInstanceOf(StorageUnavailableException.class);
        assertThatThrownBy(() -> storage.presignGet("k", "a.pdf", Duration.ofMinutes(1)))
            .isInstanceOf(StorageUnavailableException.class);
    }

    @Test
    void aHalfSetConfigurationStopsTheStart() {
        assertThatThrownBy(() -> new StorageProperties("http://localhost:8333", "", "ahms", "key", "", ""))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("STORAGE_");
    }

    @Test
    void thePublicEndpointAndRegionHaveDefaults() {
        StorageProperties set = new StorageProperties("http://localhost:8333", "", "ahms", "key", "secret", "");

        assertThat(set.publicEndpoint()).isEqualTo("http://localhost:8333");
        assertThat(set.region()).isEqualTo("us-east-1");
        assertThat(set.toString()).doesNotContain("secret");
    }
}
