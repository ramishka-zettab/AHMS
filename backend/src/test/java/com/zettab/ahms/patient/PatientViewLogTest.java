package com.zettab.ahms.patient;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.zettab.ahms.audit.AuditService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** AHMS-139: a view is remembered as logged only once its audit row has committed. */
class PatientViewLogTest {

    private final AuditService audit = mock(AuditService.class);
    private Instant now = Instant.parse("2027-01-04T03:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    };
    private final PatientViewLog log = new PatientViewLog(audit, clock);

    @AfterEach
    void clear() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void view(boolean commits) {
        TransactionSynchronizationManager.initSynchronization();
        log.record("my-queue", "1", null, List.of(7L, 7L));
        if (commits) {
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        }
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void aRolledBackViewIsLoggedAgainAndACommittedOneOnlyOnceADay() {
        view(false);
        view(true);
        view(true);
        verify(audit, times(2)).record(any());

        now = now.plusSeconds(24 * 60 * 60);
        view(true);
        verify(audit, times(3)).record(any());
    }
}
