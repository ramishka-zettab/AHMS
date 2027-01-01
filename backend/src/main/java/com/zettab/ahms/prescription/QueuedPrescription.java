package com.zettab.ahms.prescription;

import java.time.Instant;

/** A prescription waiting to be dispensed. {@code tempNo} is the number it had while its computer was offline.
 * {@code hasPhoto} says whether a photo of the paper is kept yet. */
public record QueuedPrescription(long id, String rxNo, String tempNo, String paperNo, String pid, String patientName,
        long doctorId, String doctorName, Instant eventAt, boolean hasPhoto) {
}
