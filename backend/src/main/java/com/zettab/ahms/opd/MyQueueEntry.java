package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.patient.AllergyInput;
import java.time.Instant;
import java.util.List;

/**
 * One patient of the doctor's day.
 *
 * @param tokenId       null for a booking that has not been checked in, as is {@code tokenNo}
 * @param time          when the patient arrived, is booked for, or was seen, by the list the row is in
 * @param allergyStatus {@code NOT_RECORDED}, {@code NONE_KNOWN} or {@code RECORDED}
 */
public record MyQueueEntry(Long tokenId, Long appointmentId, String tokenNo, long patientId, String pid,
        String patientName, String sexCode, int age, Instant time, PayerType visitType, String allergyStatus,
        List<AllergyInput> allergies) {
}
