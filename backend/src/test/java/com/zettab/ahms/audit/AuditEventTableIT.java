package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class AuditEventTableIT extends PostgresIntegrationTest {

    private static final String HASH = "e".repeat(64);

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    /** Runs the body in a transaction that is always rolled back, so test rows never enter the shared chain. */
    private void rolledBack(Runnable body) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    private long insertRow() {
        String unique = java.util.UUID.randomUUID().toString().replace("-", "");
        String hash = (unique + unique).substring(0, 64);
        return jdbc.queryForObject(
            "INSERT INTO audit.audit_event (at, user_id, action, entity, prev_hash, hash) "
                + "VALUES (now(), 'table-it', 'TEST', 'test', ?, ?) RETURNING id",
            Long.class, HASH, hash);
    }

    @Test
    void updateIsRejected() {
        rolledBack(() -> {
            long id = insertRow();
            assertThatThrownBy(() -> jdbc.update("UPDATE audit.audit_event SET action = 'X' WHERE id = ?", id))
                .hasMessageContaining("append-only");
        });
    }

    @Test
    void deleteIsRejected() {
        rolledBack(() -> {
            long id = insertRow();
            assertThatThrownBy(() -> jdbc.update("DELETE FROM audit.audit_event WHERE id = ?", id))
                .hasMessageContaining("append-only");
        });
    }

    @Test
    void truncateIsRejected() {
        rolledBack(() -> {
            insertRow();
            assertThatThrownBy(() -> jdbc.execute("TRUNCATE audit.audit_event"))
                .hasMessageContaining("append-only");
        });
    }

    @Test
    void hashColumnsMustBeLowercaseSha256Hex() {
        rolledBack(() -> assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO audit.audit_event (at, user_id, action, entity, prev_hash, hash) "
                + "VALUES (now(), 'u', 'A', 'e', ?, ?)", HASH, "not-a-hash"))
            .hasMessageContaining("audit_event_hash_format"));
    }

    @Test
    void ownerKeepsOnlySelectAndInsert() {
        // The test user is a superuser, so has_table_privilege() is always true; read the stored ACL instead.
        List<String> privileges = jdbc.queryForList(
            "SELECT a.privilege_type FROM pg_class c "
                + "JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "CROSS JOIN LATERAL aclexplode(c.relacl) a "
                + "WHERE n.nspname = 'audit' AND c.relname = 'audit_event' AND a.grantee = c.relowner",
            String.class);
        assertThat(privileges).contains("SELECT", "INSERT").doesNotContain("UPDATE", "DELETE", "TRUNCATE");
    }
}
