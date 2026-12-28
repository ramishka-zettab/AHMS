package com.zettab.ahms.patient;

/** Just enough to call a patient: the permanent number and the name. */
public record PatientName(String pid, String name) {
}
