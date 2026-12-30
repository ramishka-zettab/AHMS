package com.zettab.ahms.patient.document;

import com.zettab.ahms.shared.paging.PageResult;

/** A page of a patient's documents, and the size limit the screen shows next to the upload button. */
public record PatientDocumentList(PageResult<PatientDocumentView> documents, int maxSizeMb) {
}
