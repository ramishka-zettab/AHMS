package com.zettab.ahms.opd;

import java.time.Instant;

/** A patient booked for today who has not arrived. */
public record BookedEntry(long appointmentId, long doctorId, String room, String pid, String patientName,
        Instant startsAt) {
}
