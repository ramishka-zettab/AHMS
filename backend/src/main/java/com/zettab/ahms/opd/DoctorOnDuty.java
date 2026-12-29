package com.zettab.ahms.opd;

import java.time.LocalTime;

/**
 * A doctor a walk-in can be sent to.
 *
 * @param from                 first session start today, or null when there is no session
 * @param onDuty               has a session today and is not on leave
 * @param estimatedWaitMinutes for a patient arriving now; null when no token slot length is set
 */
public record DoctorOnDuty(long doctorId, String name, String title, String room, LocalTime from, LocalTime to,
        boolean onDuty, int waiting, Integer estimatedWaitMinutes) {
}
