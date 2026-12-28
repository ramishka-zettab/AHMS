package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.shared.money.Money;
import java.time.LocalDate;

/**
 * One attended encounter.
 *
 * @param appointmentId      the appointment it was checked in from, or null for a walk-in
 * @param typeChangeReason   why the type differs from what was offered, or null
 * @param consultationAmount what was charged for the consultation; null until the visit is completed
 */
public record Visit(long id, String visitNo, long patientId, long doctorId, Long appointmentId, LocalDate visitDate,
        PayerType visitType, String typeChangeReason, VisitStatus status, VisitSource source,
        Money consultationAmount) {
}
