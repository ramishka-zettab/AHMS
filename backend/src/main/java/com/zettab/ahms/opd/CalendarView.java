package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** The appointment calendar: one column per doctor for a day, or per day for one doctor's week. */
public record CalendarView(LocalDate today, List<Doctor> doctors, List<Column> columns) {

    public record Doctor(long doctorId, String name, String title, String room) {
    }

    public record Column(long doctorId, LocalDate date, boolean onLeave, List<Session> sessions,
            List<LocalTime> freeSlots, List<Entry> appointments) {
    }

    public record Session(LocalTime start, LocalTime end) {
    }

    public record Entry(long id, LocalTime time, long patientId, String pid, String patientName,
            PayerType visitType, String status, String reason) {
    }
}
