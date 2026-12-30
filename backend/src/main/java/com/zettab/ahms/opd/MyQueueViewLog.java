package com.zettab.ahms.opd;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Audits who the doctor's queue screen showed (AHMS-139). The screen asks every few seconds, so one row is written per
 * user, patient and hospital day. What was written is kept in memory: after a restart a row repeats, which is harmless.
 * It is remembered only once the row has committed, so that none goes missing.
 */
@Component
class MyQueueViewLog {

    private final AuditService audit;
    private final Clock clock;
    private final Set<View> logged = ConcurrentHashMap.newKeySet();

    MyQueueViewLog(AuditService audit, Clock clock) {
        this.audit = audit;
        this.clock = clock;
    }

    /** Call inside the transaction that reads the queue. */
    void record(String userId, String ip, Collection<Long> patientIds) {
        LocalDate today = LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
        logged.removeIf(view -> !view.day().equals(today));
        List<View> fresh = patientIds.stream().distinct()
            .map(id -> new View(userId, id, today))
            .filter(view -> !logged.contains(view))
            .toList();
        if (fresh.isEmpty()) {
            return;
        }
        for (View view : fresh) {
            audit.record(new AuditEvent(userId, null, ip, "PATIENT_RECORD_VIEWED", "patient",
                String.valueOf(view.patientId()), null, null, Map.of("view", "my-queue")));
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                logged.addAll(fresh);
            }
        });
    }

    private record View(String userId, long patientId, LocalDate day) {
    }
}
