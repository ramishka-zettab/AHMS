package com.zettab.ahms.patient;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A patient search. It is sent as a body so that names, phone numbers and NICs never appear in a URL. */
public record PatientSearchRequest(
        @Size(max = 200) @Pattern(regexp = "[^\\x00]*") String q,
        @Pattern(regexp = "PAYING|NON_PAYING") String patientType,
        @Pattern(regexp = "ACTIVE|INACTIVE") String status,
        Integer page, Integer size) {
}
