package com.zettab.ahms.patient;

import java.util.List;

/**
 * A patient as a queue shows them.
 *
 * @param patientType   the usual type, {@code PAYING} or {@code NON_PAYING}
 * @param allergyStatus {@code NOT_RECORDED}, {@code NONE_KNOWN} or {@code RECORDED}
 * @param allergies     the active ones only
 */
public record PatientBrief(String pid, String name, String sexCode, int age, String patientType,
        String allergyStatus, List<AllergyInput> allergies) {
}
