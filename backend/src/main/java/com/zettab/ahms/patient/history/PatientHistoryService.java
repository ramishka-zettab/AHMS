package com.zettab.ahms.patient.history;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Merges the events of every {@link PatientHistorySource}, newest first, and audits each view. The controller checks
 * who may call. One patient's history is small, so it is merged and paged in memory.
 */
@Service
public class PatientHistoryService {

    private static final Comparator<HistoryEvent> NEWEST_FIRST = Comparator.comparing(HistoryEvent::occurredAt)
        .thenComparing(HistoryEvent::type)
        .thenComparingLong(HistoryEvent::sourceId)
        .reversed();

    private final List<PatientHistorySource> sources;
    private final PatientRecordService patients;
    private final AuditService audit;

    PatientHistoryService(List<PatientHistorySource> sources, PatientRecordService patients, AuditService audit) {
        this.sources = List.copyOf(sources);
        this.patients = patients;
        this.audit = audit;
    }

    /** @param types the event types to show; empty means all */
    @Transactional
    public PageResult<HistoryEvent> history(long patientId, Set<HistoryEventType> types, PageQuery page,
            String userId, String ip) {
        if (patients.names(List.of(patientId)).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Set<HistoryEventType> wanted = types.isEmpty() ? Set.of(HistoryEventType.values()) : types;
        List<HistoryEvent> events = sources.stream()
            .filter(source -> !Collections.disjoint(source.types(), wanted))
            .flatMap(source -> source.events(patientId).stream())
            .filter(event -> wanted.contains(event.type()))
            .sorted(NEWEST_FIRST)
            .toList();
        audit.record(new AuditEvent(userId, null, ip, "PATIENT_RECORD_VIEWED", "patient", String.valueOf(patientId),
            null, null, Map.of("view", "history", "types",
                wanted.stream().sorted().map(Enum::name).collect(Collectors.joining(",")))));
        List<HistoryEvent> items = events.stream()
            .skip((long) page.page() * page.size())
            .limit(page.size())
            .toList();
        return PageResult.of(items, page, events.size());
    }
}
