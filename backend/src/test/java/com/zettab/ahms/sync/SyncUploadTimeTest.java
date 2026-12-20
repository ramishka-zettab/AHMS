package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** How the upload service reads the time text of a change (no database needed). */
class SyncUploadTimeTest {

    @Test
    void readsIsoTextIncludingAnOffset() {
        assertThat(SyncUploadService.parseTime("2026-12-18T08:00:00Z")).isEqualTo(Instant.parse("2026-12-18T08:00:00Z"));
        assertThat(SyncUploadService.parseTime("2026-12-18T13:30:00+05:30"))
            .isEqualTo(Instant.parse("2026-12-18T08:00:00Z"));
    }

    @Test
    void textThatCannotBeReadIsNull() {
        assertThat(SyncUploadService.parseTime("-1000000001-01-01T00:00:00Z")).isNull();
        assertThat(SyncUploadService.parseTime("not a time")).isNull();
        assertThat(SyncUploadService.parseTime("")).isNull();
        assertThat(SyncUploadService.parseTime("1766045100")).isNull();
    }

    @Test
    void textIsCutToTheAuditLimit() {
        assertThat(SyncUploadService.auditText("x".repeat(150))).hasSize(100);
        assertThat(SyncUploadService.auditText("2026-12-18T08:00:00Z")).isEqualTo("2026-12-18T08:00:00Z");
    }
}
