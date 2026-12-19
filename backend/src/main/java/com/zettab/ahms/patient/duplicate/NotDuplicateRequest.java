package com.zettab.ahms.patient.duplicate;

/** Body of "not a duplicate". The reason is checked (4 to 500 characters once trimmed) by the service. */
public record NotDuplicateRequest(String reason) {
}
