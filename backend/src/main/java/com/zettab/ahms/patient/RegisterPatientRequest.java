package com.zettab.ahms.patient;

import java.time.LocalDate;
import java.util.List;

/**
 * Full registration body. The record carries no Bean Validation annotations: {@link PatientRegistrationValidator} is
 * the only rule source, so the online and the offline (sync) paths behave the same.
 */
public record RegisterPatientRequest(String titleCode, String firstName, String lastName, String sexCode,
        LocalDate dateOfBirth, Integer ageYears, String nic, String language, String patientType,
        String referredByCode, String mobile, String otherPhone, String email, String address, String cityCode,
        EmergencyContactInput emergencyContact, String allergyStatus, List<AllergyInput> allergies,
        PrivacyNoticeInput privacyNotice) {
}
