package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The print log (AHMS-146): its rules in the database. Every test rolls back. */
class PrintLogIT extends PostgresIntegrationTest {

    private static final LocalDate DAY = LocalDate.of(2030, 3, 10);
    /** No audit row has these ids: print_log deliberately has no foreign key. */
    private static final AtomicLong IDS = new AtomicLong(900_000_000);

    @Autowired
    private PrintLogService printLog;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private void rolledBack(Runnable body) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    private static PrintLogEntry entry(String output, String language, LocalDate from, LocalDate to, Integer rows) {
        return new PrintLogEntry(IDS.incrementAndGet(), "7", "test-document", output, language, from, to, rows);
    }

    private void refused(String constraint, PrintLogEntry entry) {
        rolledBack(() -> assertThatThrownBy(() -> printLog.record(entry)).hasMessageContaining(constraint));
    }

    @Test
    void anEntryIsStoredAsGiven() {
        rolledBack(() -> {
            PrintLogEntry entry = entry("PDF", "si", DAY, DAY, 3);
            printLog.record(entry);
            assertThat(jdbc.queryForMap("SELECT user_id, document_code, output, language, row_count "
                + "FROM audit.print_log WHERE audit_event_id = ?", entry.auditEventId()))
                .containsEntry("user_id", "7").containsEntry("document_code", "test-document")
                .containsEntry("output", "PDF").containsEntry("language", "si").containsEntry("row_count", 3);
        });
    }

    @Test
    void badValuesAreRefusedByName() {
        refused("print_log_output", entry("EMAIL", "en", DAY, DAY, 0));
        refused("print_log_language", entry("PDF", "fr", DAY, DAY, 0));
        refused("print_log_period", entry("PDF", "en", DAY, DAY.minusDays(1), 0));
        refused("print_log_row_count", entry("PDF", "en", DAY, DAY, -1));
        refused("print_log_document_code_not_blank",
            new PrintLogEntry(IDS.incrementAndGet(), "7", " ", "PDF", "en", DAY, DAY, 0));
    }

    @Test
    void aRowCannotBeChangedOrRemoved() {
        for (String sql : new String[] {
                "UPDATE audit.print_log SET user_id = '8'", "DELETE FROM audit.print_log",
                "TRUNCATE audit.print_log"}) {
            rolledBack(() -> {
                printLog.record(entry("CSV", "en", DAY, DAY, 1));
                assertThatThrownBy(() -> jdbc.execute(sql)).hasMessageContaining("append-only");
            });
        }
    }

    @Test
    void itCanOnlyBeWrittenInsideTheCallersTransaction() {
        assertThatThrownBy(() -> printLog.record(entry("PDF", "en", DAY, DAY, 0)))
            .hasMessageContaining("mandatory");
    }
}
