package com.zettab.ahms.opd;

import java.util.List;

/**
 * The signed-in doctor's own OPD day.
 *
 * @param doctorId the doctor profile of the signed-in user, or null when the account has none
 * @param current  the patient with the doctor now, or null
 * @param waiting  in calling order
 * @param toArrive booked today and not checked in
 * @param seen     seen today, earliest first
 */
public record MyQueue(Long doctorId, String room, MyQueueEntry current, List<MyQueueEntry> waiting,
        List<MyQueueEntry> toArrive, List<MyQueueEntry> seen) {
}
