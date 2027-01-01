package com.zettab.ahms.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The database itself refuses what the rules forbid, whatever the application code does. */
class ChargeTableIT extends PostgresIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private long insert(String sourceModule, String sourceId, String key, String amount) {
        return jdbc.queryForObject(
            "INSERT INTO billing.charge (patient_id, payer_type, source_module, source_id, idempotency_key, kind, "
                + "description, qty, unit_price, amount, price_item_id, created_by) "
                + "VALUES (1, 'PAYING', ?, ?, ?, 'SERVICE', 'Test', 2, 10.00, ?::numeric, 1, 'table-it') RETURNING id",
            Long.class, sourceModule, sourceId, key, amount);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private void rolledBack(Runnable body) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    @Test
    void theSameSourceAndKeyTwiceIsRejected() {
        String key = key();
        long id = insert("opd", "v1", key, "20.00");
        assertThat(id).isPositive();

        assertThatThrownBy(() -> insert("opd", "v1", key, "20.00")).hasMessageContaining("charge_source_key");
    }

    @Test
    void theSameKeyUnderAnotherSourceIsRejected() {
        String key = key();
        insert("opd", "v1", key, "20.00");

        assertThatThrownBy(() -> insert("therapy", "t1", key, "20.00"))
            .hasMessageContaining("charge_idempotency_key_once");
    }

    @Test
    void amountMustEqualQuantityTimesPrice() {
        assertThatThrownBy(() -> insert("opd", "v2", key(), "21.00")).hasMessageContaining("charge_amount");
    }

    @Test
    void aChargeCannotBeDeletedOrTruncated() {
        long id = insert("opd", "v3", key(), "20.00");

        rolledBack(() -> assertThatThrownBy(() -> jdbc.update("DELETE FROM billing.charge WHERE id = ?", id))
            .hasMessageContaining("append-only"));
        // CASCADE, because sold packages point at charges: without it PostgreSQL refuses before the trigger is asked.
        rolledBack(() -> assertThatThrownBy(() -> jdbc.execute("TRUNCATE billing.charge CASCADE"))
            .hasMessageContaining("append-only"));
    }

    @Test
    void onlyTheBillingLinkCanChange() {
        long id = insert("opd", "v4", key(), "20.00");

        rolledBack(() -> assertThatThrownBy(
            () -> jdbc.update("UPDATE billing.charge SET amount = 1.00, unit_price = 0.50 WHERE id = ?", id))
            .hasMessageContaining("only status and invoice_id may change"));
        rolledBack(() -> assertThatThrownBy(
            () -> jdbc.update("UPDATE billing.charge SET description = 'Changed' WHERE id = ?", id))
            .hasMessageContaining("only status and invoice_id may change"));
    }

    @Test
    void statusMovesForwardOnceAndNeverBack() {
        long id = insert("opd", "v5", key(), "20.00");
        jdbc.update("UPDATE billing.charge SET status = 'INVOICED', invoice_id = 5 WHERE id = ?", id);

        rolledBack(() -> assertThatThrownBy(
            () -> jdbc.update("UPDATE billing.charge SET status = 'UNBILLED', invoice_id = NULL WHERE id = ?", id))
            .hasMessageContaining("may only move from UNBILLED"));
        rolledBack(() -> assertThatThrownBy(
            () -> jdbc.update("UPDATE billing.charge SET status = 'REVERSED', invoice_id = NULL WHERE id = ?", id))
            .hasMessageContaining("may only move from UNBILLED"));
    }

    @Test
    void anInvoicedChargeNeedsAnInvoiceAndOnlyThen() {
        long id = insert("opd", "v6", key(), "20.00");

        rolledBack(() -> assertThatThrownBy(
            () -> jdbc.update("UPDATE billing.charge SET status = 'INVOICED' WHERE id = ?", id))
            .hasMessageContaining("charge_invoice_link"));
    }
}
