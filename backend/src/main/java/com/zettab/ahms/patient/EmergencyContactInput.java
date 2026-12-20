package com.zettab.ahms.patient;

/** The emergency contact of a full registration. */
public record EmergencyContactInput(String name, String relationshipCode, String phone) {
}
