package com.zettab.ahms.patient;

import java.time.LocalDate;
import java.util.List;

/** The patient profile: demographics, contact and allergy status. No clinical notes. */
public record PatientDetails(long id, String pid, String titleCode, String firstName, String lastName,
        String sexCode, LocalDate dateOfBirth, boolean dobEstimated, int age, String nic, String language,
        String patientType, String status, String allergyStatus, List<AllergyInput> allergies, String mobile,
        String email, String address, String cityCode, EmergencyContactInput emergencyContact,
        boolean privacyNoticeSigned, long version) {
}
