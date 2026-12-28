package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;

/**
 * One patient in a queue.
 *
 * @param late true when a booked patient arrived too late to keep the booking's priority
 */
public record QueueEntry(long tokenId, String tokenNo, long patientId, String pid, String patientName,
        PayerType visitType, boolean late) {
}
