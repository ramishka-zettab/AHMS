package com.zettab.ahms.patient.document;

import java.time.Instant;

/** One document in a patient's list. The storage key is never sent out. */
public record PatientDocumentView(long id, String name, String contentType, long sizeBytes, Instant uploadedAt,
    String uploadedBy) {
}
