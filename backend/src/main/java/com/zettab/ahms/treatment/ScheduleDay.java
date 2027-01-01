package com.zettab.ahms.treatment;


import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * One day of the scheduler.
 *
 * @param slotTimes     when a session may start; empty while the hospital has not set them, and then nothing can be booked
 * @param bufferMinutes free time after a session; null while not set, and then nothing can be booked
 */
public record ScheduleDay(LocalDate date, List<LocalTime> slotTimes, Integer bufferMinutes, boolean sameSexRule,
        List<TherapyRoomView> rooms, List<Therapist> therapists, List<SessionView> sessions) {

    public record Therapist(long id, String name, String genderCode, boolean active) {
    }
}
