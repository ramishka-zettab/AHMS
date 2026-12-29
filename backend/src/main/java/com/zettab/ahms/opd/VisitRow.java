package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;
import java.time.Instant;

/** One of today's visits, as reception sees it. No clinical content. */
public record VisitRow(long visitId, String visitNo, Instant arrivedAt, String tokenNo, long patientId, String pid,
        String patientName, long doctorId, String doctorName, String room, PayerType visitType, Status status,
        Billing billing) {

    public enum Status {
        WAITING, IN_CONSULTATION, COMPLETED
    }

    public enum Billing {
        NO_CHARGE, OPEN, TO_BILL, BILLED
    }
}
