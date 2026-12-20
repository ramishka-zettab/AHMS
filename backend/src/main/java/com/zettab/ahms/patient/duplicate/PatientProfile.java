package com.zettab.ahms.patient.duplicate;

import java.time.LocalDate;

/** The fields of a patient that duplicate scoring compares. Any of them may be null. */
public record PatientProfile(long id, String firstName, String lastName, LocalDate dateOfBirth, String mobile,
        String nic) {
}
