package com.zettab.ahms.treatment;


import java.time.LocalTime;
import java.util.List;

/**
 * A session as the scheduler shows it.
 *
 * @param time     when it starts, in the hospital's time
 * @param endsAt   when the patient is free
 * @param freeFrom when the room and the therapists are free, after the buffer
 */
public record SessionView(long id, String pid, String patientName, long therapyId, String therapyNameEn,
        String therapyNameSi, String therapyNameTa, long roomId, List<Long> therapistIds, LocalTime time,
        LocalTime endsAt, LocalTime freeFrom, SessionStatus status, String reasonCode) {
}
