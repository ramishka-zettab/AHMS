package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class UploadWarningTest {

    private static final Instant NOW = Instant.parse("2026-03-10T12:00:00Z");
    private static final Duration WARN = Duration.ofHours(4);
    private static final Duration ALERT = Duration.ofHours(24);

    private static UploadWarning at(Duration ago) {
        return UploadWarning.of(NOW.minus(ago), NOW, WARN, ALERT);
    }

    @Test
    void recentUploadHasNoWarning() {
        assertThat(at(Duration.ofHours(3).plusMinutes(59))).isEqualTo(UploadWarning.NONE);
    }

    @Test
    void warningStartsAtTheWarnThreshold() {
        assertThat(at(Duration.ofHours(4))).isEqualTo(UploadWarning.WARNING);
        assertThat(at(Duration.ofHours(23).plusMinutes(59))).isEqualTo(UploadWarning.WARNING);
    }

    @Test
    void alertStartsAtTheAlertThreshold() {
        assertThat(at(Duration.ofHours(24))).isEqualTo(UploadWarning.ALERT);
        assertThat(at(Duration.ofDays(30))).isEqualTo(UploadWarning.ALERT);
    }

    @Test
    void aTimeInTheFutureIsNotAWarning() {
        assertThat(UploadWarning.of(NOW.plusSeconds(60), NOW, WARN, ALERT)).isEqualTo(UploadWarning.NONE);
    }
}
