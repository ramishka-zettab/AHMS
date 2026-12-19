package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.io.IOException;
import java.io.StringWriter;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import com.zettab.ahms.support.PostgresIntegrationTest;

class AuditLogQueryServiceIT extends PostgresIntegrationTest {

    @Autowired
    AuditLogQueryService service;

    @Autowired
    AuditService audit;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private static String marker() {
        return "it-" + UUID.randomUUID();
    }

    private AuditRecord record(String user, String action, String entityId) {
        return audit.record(new AuditEvent(user, "dev-1", "10.1.1.1", action, "patient", entityId,
            null, null, Map.of("k", "v")));
    }

    @Test
    void searchFiltersByUserNewestFirstAndPages() {
        String user = marker();
        tx.executeWithoutResult(status -> {
            record(user, "A_ONE", "E-1");
            record(user, "A_TWO", "E-2");
            record(user, "A_THREE", "E-3");
            record("someone-else", "A_FOUR", "E-4");

            PageResult<AuditLogEntry> all = service.search(new AuditLogFilter(user, null, null, null),
                new PageQuery(0, 10));
            assertThat(all.totalItems()).isEqualTo(3);
            assertThat(all.items()).extracting(AuditLogEntry::action).containsExactly("A_THREE", "A_TWO", "A_ONE");

            AuditLogEntry first = all.items().get(2);
            assertThat(first.userId()).isEqualTo(user);
            assertThat(first.deviceId()).isEqualTo("dev-1");
            assertThat(first.ipAddress()).isEqualTo("10.1.1.1");
            assertThat(first.entity()).isEqualTo("patient");
            assertThat(first.entityId()).isEqualTo("E-1");
            assertThat(first.details()).contains("\"k\"").contains("\"v\"");
            assertThat(first.at()).isNotNull();

            PageResult<AuditLogEntry> second = service.search(new AuditLogFilter(user, null, null, null),
                new PageQuery(1, 2));
            assertThat(second.items()).extracting(AuditLogEntry::action).containsExactly("A_ONE");
            assertThat(second.totalItems()).isEqualTo(3);
            assertThat(second.totalPages()).isEqualTo(2);
            status.setRollbackOnly();
        });
    }

    @Test
    void searchFiltersByDateRangeFromInclusiveToExclusive() {
        String user = marker();
        tx.executeWithoutResult(status -> {
            AuditRecord a = record(user, "TIME_A", "E-1");
            AuditRecord b = record(user, "TIME_B", "E-2");
            Instant atA = jdbc.queryForObject("SELECT at FROM audit.audit_event WHERE id = ?",
                java.sql.Timestamp.class, a.id()).toInstant();
            Instant atB = jdbc.queryForObject("SELECT at FROM audit.audit_event WHERE id = ?",
                java.sql.Timestamp.class, b.id()).toInstant();
            assertThat(atB).isAfterOrEqualTo(atA);

            // from is inclusive: a window starting exactly at A's time includes A
            assertThat(service.search(new AuditLogFilter(user, atA, null, null), new PageQuery(0, 10)).totalItems())
                .isEqualTo(2);
            // to is exclusive: a window ending exactly at A's time excludes A
            assertThat(service.search(new AuditLogFilter(user, null, atA, null), new PageQuery(0, 10)).totalItems())
                .isZero();
            assertThat(service.search(new AuditLogFilter(user, atA.plusSeconds(3600), null, null),
                new PageQuery(0, 10)).totalItems()).isZero();
            status.setRollbackOnly();
        });
    }

    @Test
    void textSearchIsCaseInsensitiveContainsAndEscapesWildcards() {
        String user = marker();
        tx.executeWithoutResult(status -> {
            record(user, "BILL_PAID", "invoice-77");
            record(user, "BILL_VOIDED", "50%_off");
            record(user, "OTHER", "x");

            assertThat(actions(user, "bill_p")).containsExactly("BILL_PAID");
            assertThat(actions(user, "INVOICE-7")).containsExactly("BILL_PAID");
            assertThat(actions(user, "bill")).containsExactlyInAnyOrder("BILL_PAID", "BILL_VOIDED");
            // % and _ match literally, not as wildcards
            assertThat(actions(user, "%")).containsExactly("BILL_VOIDED");
            assertThat(actions(user, "0%_o")).containsExactly("BILL_VOIDED");
            assertThat(actions(user, "_")).containsExactlyInAnyOrder("BILL_PAID", "BILL_VOIDED");
            assertThat(actions(user, "b_ll")).isEmpty();
            // the user id is searched too
            assertThat(service.search(new AuditLogFilter(null, null, null, user), new PageQuery(0, 10))
                .totalItems()).isEqualTo(3);
            status.setRollbackOnly();
        });
    }

    private List<String> actions(String user, String q) {
        return service.search(new AuditLogFilter(user, null, null, q), new PageQuery(0, 10)).items().stream()
            .map(AuditLogEntry::action).toList();
    }

    @Test
    void findReturnsOneEntryOrEmpty() {
        String user = marker();
        tx.executeWithoutResult(status -> {
            AuditRecord r = record(user, "FIND_ME", "E-1");
            assertThat(service.find(r.id())).hasValueSatisfying(e -> {
                assertThat(e.action()).isEqualTo("FIND_ME");
                assertThat(e.deviceId()).isEqualTo("dev-1");
            });
            assertThat(service.find(-1L)).isEmpty();
            status.setRollbackOnly();
        });
    }

    @Test
    void exportRecordsAnAuditRowFirstAndStreamsMatchingRowsOldestFirst() throws IOException {
        String user = marker();
        record(user, "EXP_ONE", "E-1");
        record(user, "EXP_TWO", "=cmd");
        record("someone-else", "EXP_OTHER", "E-3");

        Instant from = Instant.parse("2020-01-01T00:00:00Z");
        StringWriter out = new StringWriter();
        service.exportCsv(new AuditLogFilter(user, from, null, "secret-name"), "unauthenticated", "10.9.9.9", out);

        // the export row: actor, entity, references only, never the q text
        List<AuditLogEntry> logged = service.search(
            new AuditLogFilter("unauthenticated", null, null, "AUDIT_LOG_EXPORTED"), new PageQuery(0, 100)).items();
        AuditLogEntry export = logged.stream().filter(e -> e.details().contains(user)).findFirst().orElseThrow();
        assertThat(export.action()).isEqualTo("AUDIT_LOG_EXPORTED");
        assertThat(export.entity()).isEqualTo("audit_event");
        assertThat(export.ipAddress()).isEqualTo("10.9.9.9");
        assertThat(export.details()).contains("\"userFilter\"").contains(user).contains("\"from\"")
            .contains("2020-01-01T00:00:00Z").contains("\"textSearch\"").contains("true")
            .doesNotContain("secret-name").doesNotContain("\"to\"");

        String[] lines = out.toString().split("\r\n");
        assertThat(lines[0]).isEqualTo(
            "id,at,user_id,device_id,ip_address,action,entity,entity_id,before_hash,after_hash,details");
        // q = "secret-name" matches nothing, so only the header
        assertThat(lines).hasSize(1);

        StringWriter all = new StringWriter();
        service.exportCsv(new AuditLogFilter(user, null, null, null), "unauthenticated", "10.9.9.9", all);
        String[] rows = all.toString().split("\r\n");
        assertThat(rows).hasSize(3);
        assertThat(rows[1]).contains("EXP_ONE");
        assertThat(rows[2]).contains("EXP_TWO").contains("'=cmd");
    }

    @Test
    void exportWithoutTextOrDatesRecordsOnlyTheUserFilter() throws IOException {
        String user = marker();
        service.exportCsv(new AuditLogFilter(user, null, null, null), "unauthenticated", null, new StringWriter());
        AuditLogEntry export = service.search(new AuditLogFilter("unauthenticated", null, null, "AUDIT_LOG_EXPORTED"),
            new PageQuery(0, 100)).items().stream().filter(e -> e.details().contains(user)).findFirst()
            .orElseThrow();
        assertThat(export.details()).doesNotContain("textSearch").doesNotContain("\"from\"")
            .doesNotContain("\"to\"");
    }
}
