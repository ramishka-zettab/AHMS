package com.zettab.ahms.patient.history;

import java.util.List;
import java.util.Set;

/**
 * How a module adds its events to the clinical history: declare a bean of this type. The history service picks it up,
 * merges, sorts, filters and pages the events, and audits the view, so a source only reads.
 *
 * <p>Rules for a source:
 * <ul>
 * <li>Read only the module's own tables, with bound parameters, and only for the patient asked about.</li>
 * <li>Never return money, payment or billing state, or stock levels: doctors read this and must not see them.</li>
 * <li>Do not drop corrected or voided records; say their state in {@code details}.</li>
 * <li>Do not check permissions or write audit rows. The caller has done both.</li>
 * </ul>
 *
 * <p>See {@code docs/api/patient-history.md}.
 */
public interface PatientHistorySource {

    /** The event types this source can return. It is not asked when the filter excludes all of them. */
    Set<HistoryEventType> types();

    /** Every event of the patient, in any order; empty when there is none. */
    List<HistoryEvent> events(long patientId);
}
