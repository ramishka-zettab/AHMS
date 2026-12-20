package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** How the upload service reads the time of a change (no database needed). */
class SyncUploadTimeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode node(String json) {
        return JSON.readTree(json);
    }

    @Test
    void readsIsoTextIncludingAnOffset() {
        assertThat(SyncUploadService.parseTime(node("\"2026-12-18T08:00:00Z\"")))
            .isEqualTo(Instant.parse("2026-12-18T08:00:00Z"));
        assertThat(SyncUploadService.parseTime(node("\"2026-12-18T13:30:00+05:30\"")))
            .isEqualTo(Instant.parse("2026-12-18T08:00:00Z"));
    }

    @Test
    void textThatCannotBeReadIsNull() {
        assertThat(SyncUploadService.parseTime(node("\"-1000000001-01-01T00:00:00Z\""))).isNull();
        assertThat(SyncUploadService.parseTime(node("\"not a time\""))).isNull();
        assertThat(SyncUploadService.parseTime(node("\"\""))).isNull();
        assertThat(SyncUploadService.parseTime(node("\"1766045100\""))).isNull();
    }

    @Test
    void aValueThatIsNotTextIsNull() {
        assertThat(SyncUploadService.parseTime(node("1766045100"))).isNull();
        assertThat(SyncUploadService.parseTime(node("true"))).isNull();
        assertThat(SyncUploadService.parseTime(node("{\"a\":1}"))).isNull();
        assertThat(SyncUploadService.parseTime(node("[\"2026-12-18T08:00:00Z\"]"))).isNull();
        assertThat(SyncUploadService.parseTime(null)).isNull();
    }

    @Test
    void textIsCutToTheAuditLimit() {
        assertThat(SyncUploadService.auditText(node("\"" + "x".repeat(150) + "\""))).hasSize(100);
        assertThat(SyncUploadService.auditText(node("\"2026-12-18T08:00:00Z\""))).isEqualTo("2026-12-18T08:00:00Z");
    }

    @Test
    void aValueThatIsNotTextGoesToTheAuditAsItsJsonCutToTheLimit() {
        assertThat(SyncUploadService.auditText(node("{\"a\":1}"))).isEqualTo("{\"a\":1}");
        assertThat(SyncUploadService.auditText(node("1766045100"))).isEqualTo("1766045100");
        assertThat(SyncUploadService.auditText(node("{\"a\":\"" + "x".repeat(150) + "\"}"))).hasSize(100);
    }
}
