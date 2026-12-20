package com.zettab.ahms.patient;

/** What a registration answers with: the new record's id and its permanent number. Nothing else about the patient. */
public record PatientRegistrationView(long id, String pid, boolean quickRegistered) {
}
