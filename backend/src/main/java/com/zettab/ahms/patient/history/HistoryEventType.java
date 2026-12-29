package com.zettab.ahms.patient.history;

/**
 * The kinds of event a history can hold, and the values of the {@code type} filter. PRESCRIPTION, DISPENSING,
 * ADMISSION and TREATMENT have no source until the pharmacy, inpatient and treatment modules add one.
 */
public enum HistoryEventType {
    REGISTRATION, ALLERGY, VISIT, PRESCRIPTION, DISPENSING, ADMISSION, TREATMENT
}
