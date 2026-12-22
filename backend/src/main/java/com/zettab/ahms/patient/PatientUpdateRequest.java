package com.zettab.ahms.patient;

/**
 * The details reception may change. {@code version} is the one the profile was read with, so two people cannot
 * silently overwrite each other. A null {@code emergencyContact} leaves the contact as it is.
 */
public record PatientUpdateRequest(Long version, String mobile, String email, String address, String cityCode,
        String patientType, EmergencyContactInput emergencyContact) {
}
