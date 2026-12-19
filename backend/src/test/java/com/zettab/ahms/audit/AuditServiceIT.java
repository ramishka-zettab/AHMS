package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class AuditServiceIT extends PostgresIntegrationTest {

    private static final int CONCURRENT_CALLS = 20;

    @Autowired
    AuditService audit;

    @Autowired
    AuditChainVerifier verifier;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private static AuditEvent event(String action) {
        return new AuditEvent("service-it", "dev-1", "10.0.0.1", action, "patient", "P-1",
            null, null, Map.of("reason", "R1"));
    }

    private record Stored(Timestamp at, String prevHash, String hash) {
    }

    private Stored stored(long id) {
        return jdbc.queryForObject("SELECT at, prev_hash, hash FROM audit.audit_event WHERE id = ?",
            (rs, n) -> new Stored(rs.getTimestamp("at"), rs.getString("prev_hash"), rs.getString("hash")), id);
    }

    @Test
    void rowIsChainedToThePreviousRowAndItsHashRecomputes() {
        AuditEvent first = event("TEST_FIRST");
        AuditEvent second = event("TEST_SECOND");
        AuditRecord a = audit.record(first);
        AuditRecord b = audit.record(second);

        assertThat(stored(b.id()).prevHash()).isEqualTo(a.hash());
        Stored row = stored(b.id());
        String recomputed = AuditHasher.hash(row.prevHash(), row.at().toInstant(), second,
            AuditHasher.detailsJson(second.details()));
        assertThat(row.hash()).isEqualTo(b.hash()).isEqualTo(recomputed);
    }

    @Test
    void readAccessEventIsRecordedAndChained() {
        AuditRecord before = audit.record(event("TEST_BEFORE_READ"));
        AuditRecord read = audit.record(new AuditEvent("service-it", null, null, "PATIENT_RECORD_VIEWED",
            "patient", "P-9", null, null, null));

        assertThat(stored(read.id()).prevHash()).isEqualTo(before.hash());
        assertThat(jdbc.queryForObject("SELECT action FROM audit.audit_event WHERE id = ?", String.class, read.id()))
            .isEqualTo("PATIENT_RECORD_VIEWED");
    }

    @Test
    void blankRequiredFieldsAreRejected() {
        assertThatThrownBy(() -> audit.record(new AuditEvent("u", null, null, " ", "e", null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> audit.record(new AuditEvent("", null, null, "A", "e", null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> audit.record(new AuditEvent("u", null, null, "A", null, null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void auditRowRollsBackWithTheCallersTransaction() {
        long[] id = new long[1];
        tx.executeWithoutResult(status -> {
            id[0] = audit.record(event("TEST_ROLLED_BACK")).id();
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE id = ?", Integer.class, id[0]))
            .isZero();
    }

    @Test
    void concurrentRecordsLeaveTheChainIntact() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT_CALLS);
        try {
            List<Future<AuditRecord>> calls = new ArrayList<>();
            for (int i = 0; i < CONCURRENT_CALLS; i++) {
                String action = "TEST_CONCURRENT_" + i;
                calls.add(pool.submit(() -> tx.execute(status -> audit.record(event(action)))));
            }
            for (Future<AuditRecord> call : calls) {
                assertThat(call.get()).isNotNull();
            }
        } finally {
            pool.shutdownNow();
        }
        AuditChainResult result = verifier.verify();
        assertThat(result.intact()).as("first broken id: %s", result.firstBrokenId()).isTrue();
        assertThat(result.rowsChecked()).isGreaterThanOrEqualTo(CONCURRENT_CALLS);
    }
}
