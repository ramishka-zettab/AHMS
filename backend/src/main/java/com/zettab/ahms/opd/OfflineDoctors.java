package com.zettab.ahms.opd;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * The active doctors as a computer keeps them, so it can work out who is on duty on a day it has no connection.
 *
 * @param date the day the waiting counts are of
 */
public record OfflineDoctors(LocalDate date, List<Doctor> doctors) {

    public record Doctor(long doctorId, String name, String title, String room, int waiting, List<Session> sessions,
            List<Leave> leave) {
    }

    /** @param weekday 1 is Monday */
    public record Session(int weekday, LocalTime from, LocalTime to) {
    }

    /** Dates only: why a doctor is away stays on the server. */
    public record Leave(LocalDate from, LocalDate to) {
    }
}
