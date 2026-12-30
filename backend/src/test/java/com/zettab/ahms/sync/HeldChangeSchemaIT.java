package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The rules {@code V044} puts on {@code sync.held_change} (AHMS-273). Every test rolls back. */
class HeldChangeSchemaIT extends PostgresIntegrationTest {

    private static final String SETTLE = "UPDATE sync.held_change SET settled_by = 'u', settled_at = now(), ";
    /** Other tests leave their rows, which cannot be deleted. */
    private static final String OWN = " WHERE device_id = 'SCHEMA1'";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    private void rolledBack(Runnable test) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            test.run();
        });
    }

    private void insert(String key, long seq) {
        insert(key, seq, "a");
    }

    private void insert(String key, long seq, String hashDigit) {
        jdbc.update("INSERT INTO sync.held_change (device_id, idempotency_key, seq, author_id, sender_id, change_type, "
            + "received_at, sealed_copy, copy_hash) VALUES ('SCHEMA1', ?, ?, 'a', 's', 'test.note', now(), "
            + "'{}'::jsonb, repeat(?, 64))", key, seq, hashDigit);
    }

    /** One refused statement per transaction: PostgreSQL aborts the transaction on the first error. */
    private void refused(String sql, String reason) {
        rolledBack(() -> {
            insert("k1", 1);
            assertThatThrownBy(() -> jdbc.execute(sql)).hasMessageContaining(reason);
        });
    }

    @Test
    void rowsAreNeverDeleted() {
        refused("DELETE FROM sync.held_change" + OWN, "never deleted");
        refused("TRUNCATE sync.held_change", "never deleted");
    }

    @Test
    void whatWasReceivedCannotBeRewritten() {
        for (String set : new String[] {"device_id = 'X'", "idempotency_key = 'x'", "seq = 9", "author_id = 'x'",
                "sender_id = 'x'", "change_type = 'x'", "temp_number = 'x'", "event_at = now()",
                "entered_at = now()", "received_at = now() + interval '1 day'",
                "sealed_copy = '{\"data\":\"x\"}'::jsonb", "copy_hash = repeat('b', 64)"}) {
            refused(SETTLE + "status = 'REFUSED', " + set + OWN, "cannot be rewritten");
        }
    }

    @Test
    void anOpenRowIsOnlySettled() {
        refused("UPDATE sync.held_change SET result_code = 'X'" + OWN, "only an open");
        refused("UPDATE sync.held_change SET sealed_copy = NULL" + OWN, "only an open");
    }

    @Test
    void aSettledRowIsFinal() {
        rolledBack(() -> {
            insert("k1", 1);
            assertThat(jdbc.update(SETTLE + "status = 'REFUSED'" + OWN)).isEqualTo(1);
            assertThatThrownBy(() -> jdbc.update(SETTLE + "status = 'APPROVED', sealed_copy = NULL" + OWN))
                .hasMessageContaining("only an open");
        });
    }

    @Test
    void theCopyIsClearedWhenAppliedAndKeptWhenRefused() {
        rolledBack(() -> {
            insert("k1", 1);
            insert("k2", 2);
            assertThat(jdbc.update(SETTLE + "status = 'APPROVED', sealed_copy = NULL" + OWN
                + " AND idempotency_key = 'k1'")).isEqualTo(1);
            assertThat(jdbc.update(SETTLE + "status = 'BY_AUTHOR', sealed_copy = NULL" + OWN
                + " AND idempotency_key = 'k2'")).isEqualTo(1);
        });
        refused(SETTLE + "status = 'APPROVED'" + OWN, "held_change_copy_kept_until_applied");
        refused(SETTLE + "status = 'REFUSED', sealed_copy = NULL" + OWN, "held_change_copy_kept_until_applied");
    }

    @Test
    void severalRowsMayShareAKeyOrANumber() {
        rolledBack(() -> {
            insert("k1", 1, "a");
            insert("k1", 1, "b");
            insert("k2", 1, "a");
            insert("k1", 2, "c");
        });
    }

    @Test
    void theStatesAndKeysAreConstrained() {
        refused("UPDATE sync.held_change SET status = 'REFUSED'" + OWN, "held_change_settled_complete");
        refused(SETTLE + "status = 'LATER', sealed_copy = NULL" + OWN, "held_change_status");
        rolledBack(() -> {
            insert("k1", 1);
            assertThatThrownBy(() -> insert("k1", 1)).hasMessageContaining("held_change_copy_once");
        });
        rolledBack(() -> assertThatThrownBy(() -> insert("k1", 1, "z"))
            .hasMessageContaining("held_change_copy_hash_format"));
        rolledBack(() -> assertThatThrownBy(() -> insert("k1", 0)).hasMessageContaining("held_change_seq_positive"));
    }
}
