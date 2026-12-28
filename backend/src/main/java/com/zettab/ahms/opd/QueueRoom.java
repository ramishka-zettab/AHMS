package com.zettab.ahms.opd;

import java.util.List;

/**
 * One doctor's queue today.
 *
 * @param current the patient now with the doctor, or null
 * @param waiting in the order they will be called
 */
public record QueueRoom(long doctorId, String room, String title, QueueEntry current, List<QueueEntry> waiting) {
}
