package com.zettab.ahms.opd;

import java.time.LocalDate;
import java.util.List;

/** The current week, Monday to Sunday in hospital time, for every active doctor, and the leave still to come. */
public record WeekSchedule(LocalDate weekStart, LocalDate today, List<Doctor> doctors, List<Leave> upcomingLeave) {

    /** @param days seven, Monday first */
    public record Doctor(long doctorId, String name, String title, String room, String registrationNumber,
            List<Day> days) {
    }

    /** @param booked that day's appointments that are not cancelled */
    public record Day(LocalDate date, boolean onLeave, int booked, List<SessionView> sessions) {
    }

    public record Leave(long id, long doctorId, String doctorName, LocalDate from, LocalDate to, String reason,
            int toMove) {
    }
}
