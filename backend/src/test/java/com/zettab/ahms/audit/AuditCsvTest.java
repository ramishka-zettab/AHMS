package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.StringWriter;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AuditCsvTest {

    private static String cell(String value) {
        return AuditCsv.cell(value);
    }

    @Test
    void headerListsTheColumns() throws IOException {
        StringWriter out = new StringWriter();
        AuditCsv.writeHeader(out);
        assertThat(out.toString()).isEqualTo(
            "id,at,user_id,device_id,ip_address,action,entity,entity_id,before_hash,after_hash,details\r\n");
    }

    @Test
    void plainAndNullCellsAreWrittenAsIs() {
        assertThat(cell("abc")).isEqualTo("abc");
        assertThat(cell(null)).isEmpty();
        assertThat(cell("")).isEmpty();
    }

    @Test
    void cellsWithSpecialCharactersAreQuoted() {
        assertThat(cell("a,b")).isEqualTo("\"a,b\"");
        assertThat(cell("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(cell("a\nb")).isEqualTo("\"a\nb\"");
        assertThat(cell("a\rb")).isEqualTo("\"a\rb\"");
    }

    @Test
    void cellsThatStartLikeAFormulaGetAGuardPrefix() {
        assertThat(cell("=SUM(A1)")).isEqualTo("'=SUM(A1)");
        assertThat(cell("+1")).isEqualTo("'+1");
        assertThat(cell("-1")).isEqualTo("'-1");
        assertThat(cell("@x")).isEqualTo("'@x");
        assertThat(cell("\tx")).isEqualTo("'\tx");
        assertThat(cell("\rx")).isEqualTo("\"'\rx\"");
        assertThat(cell("=a,b")).isEqualTo("\"'=a,b\"");
    }

    @Test
    void rowIsWrittenInColumnOrderWithIsoUtcTime() throws IOException {
        AuditLogEntry entry = new AuditLogEntry(7L, Instant.parse("2026-01-02T03:04:05.123456Z"), "u1", null,
            "10.0.0.1", "ACT", "patient", "P-1", null, null, "{\"k\":\"v\"}");
        StringWriter out = new StringWriter();
        AuditCsv.writeRow(out, entry);
        assertThat(out.toString()).isEqualTo(
            "7,2026-01-02T03:04:05.123456Z,u1,,10.0.0.1,ACT,patient,P-1,,,\"{\"\"k\"\":\"\"v\"\"}\"\r\n");
    }
}
