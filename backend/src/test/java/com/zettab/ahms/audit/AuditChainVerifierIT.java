package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class AuditChainVerifierIT extends PostgresIntegrationTest {

    @Autowired
    AuditService audit;

    @Autowired
    AuditChainVerifier verifier;

    @Autowired
    AuditChainVerificationJob job;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private AuditRecord record(String action) {
        return audit.record(new AuditEvent("verifier-it", null, null, action, "patient", "P-1",
            null, null, Map.of("k", "v")));
    }

    @Test
    void intactChainPasses() {
        tx.executeWithoutResult(status -> {
            record("TEST_INTACT_1");
            record("TEST_INTACT_2");
            AuditChainResult result = verifier.verify();
            assertThat(result.intact()).isTrue();
            assertThat(result.firstBrokenId()).isNull();
            assertThat(result.rowsChecked()).isGreaterThanOrEqualTo(2);
            status.setRollbackOnly();
        });
    }

    @Test
    void forgedRowWithAWrongHashIsDetected() {
        tx.executeWithoutResult(status -> {
            record("TEST_BEFORE_FORGERY");
            String last = jdbc.queryForObject("SELECT hash FROM audit.audit_event ORDER BY id DESC LIMIT 1",
                String.class);
            long forgedId = jdbc.queryForObject(
                "INSERT INTO audit.audit_event (at, user_id, action, entity, prev_hash, hash) "
                    + "VALUES (now(), 'forger', 'FORGED', 'patient', ?, ?) RETURNING id",
                Long.class, last, "f".repeat(64));

            AuditChainResult result = verifier.verify();
            assertThat(result.intact()).isFalse();
            assertThat(result.firstBrokenId()).isEqualTo(forgedId);
            status.setRollbackOnly();
        });
    }

    @Test
    void editedRowIsDetected() {
        tx.executeWithoutResult(status -> {
            AuditRecord victim = record("TEST_TO_BE_EDITED");
            record("TEST_AFTER_EDIT");
            // Simulate a privileged attacker: DDL is transactional in PostgreSQL, so this is undone by the rollback.
            jdbc.execute("ALTER TABLE audit.audit_event DISABLE TRIGGER USER");
            jdbc.execute("GRANT UPDATE ON audit.audit_event TO CURRENT_USER");
            jdbc.update("UPDATE audit.audit_event SET action = 'EDITED' WHERE id = ?", victim.id());

            AuditChainResult result = verifier.verify();
            assertThat(result.intact()).isFalse();
            assertThat(result.firstBrokenId()).isEqualTo(victim.id());
            status.setRollbackOnly();
        });
    }

    @Test
    void jobReportsTheVerifierResult() {
        record("TEST_JOB");
        AuditChainResult result = job.run();
        assertThat(result.intact()).isTrue();
    }
}
