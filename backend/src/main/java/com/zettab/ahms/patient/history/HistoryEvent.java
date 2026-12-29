package com.zettab.ahms.patient.history;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One line of a patient's history.
 *
 * @param reference the number staff know the record by (PID, visit number, paper prescription number), or null
 * @param sourceId  the id of the record in the module that owns it
 * @param details   codes and clinical text for the screen; a key with no value is left out. Never money, payment or
 *                  billing state, or stock levels
 */
public record HistoryEvent(HistoryEventType type, Instant occurredAt, String reference, long sourceId,
        Map<String, String> details) {

    public HistoryEvent {
        Map<String, String> present = new LinkedHashMap<>(details);
        present.values().removeIf(value -> value == null);
        details = Map.copyOf(present);
    }
}
