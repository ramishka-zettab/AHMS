package com.zettab.ahms.patient;

/** One row of the patient list. */
public record PatientSummary(long id, String pid, String name, String sexCode, int age, String mobile,
        String patientType, String status) {
}
