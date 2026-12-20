package com.zettab.ahms.patient;

import java.time.LocalDate;

/** Quick (walk-in) registration body. The allergy status is stored as NOT_RECORDED, so it is not sent. */
public record QuickRegisterPatientRequest(String titleCode, String firstName, String lastName, String sexCode,
        LocalDate dateOfBirth, Integer ageYears, String mobile, String language, String patientType,
        PrivacyNoticeInput privacyNotice) {
}
