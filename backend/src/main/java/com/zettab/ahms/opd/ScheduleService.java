package com.zettab.ahms.opd;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.UserNameService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Weekly sessions and leave, and what follows from them: the week view and the free slots appointments are booked
 * into. Sessions are removed by making them inactive. Audit rows carry ids only, never the leave reason.
 */
@Service
public class ScheduleService {

    private static final int DAYS = 7;
    private static final int MINUTES_PER_HOUR = 60;

    private final JdbcTemplate jdbc;
    private final UserNameService users;
    private final SettingsService settings;
    private final AuditService audit;
    private final Clock clock;

    ScheduleService(JdbcTemplate jdbc, UserNameService users, SettingsService settings, AuditService audit,
            Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public WeekSchedule week() {
        LocalDate today = today();
        LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
        LocalDate sunday = monday.plusDays(DAYS - 1L);

        Map<Long, Map<Integer, List<SessionView>>> sessions = new HashMap<>();
        jdbc.query("SELECT id, doctor_id, weekday, start_time, end_time FROM opd.schedule WHERE active "
            + "ORDER BY start_time, id", rs -> {
                sessions.computeIfAbsent(rs.getLong("doctor_id"), id -> new HashMap<>())
                    .computeIfAbsent(rs.getInt("weekday"), day -> new ArrayList<>())
                    .add(new SessionView(rs.getLong("id"), rs.getTime("start_time").toLocalTime(),
                        rs.getTime("end_time").toLocalTime()));
            });
        Map<Long, Map<LocalDate, Integer>> booked = new HashMap<>();
        jdbc.query("SELECT doctor_id, (starts_at AT TIME ZONE ?)::date AS day, count(*) AS booked "
                + "FROM opd.appointment WHERE status <> 'CANCELLED' "
                + "AND (starts_at AT TIME ZONE ?)::date BETWEEN ? AND ? GROUP BY doctor_id, day",
            rs -> {
                booked.computeIfAbsent(rs.getLong("doctor_id"), id -> new HashMap<>())
                    .put(rs.getDate("day").toLocalDate(), rs.getInt("booked"));
            }, zone(), zone(), monday, sunday);
        // Everything that has not ended: it covers this week's cells and the upcoming list.
        List<LeaveRow> leave = jdbc.query("SELECT id, doctor_id, from_date, to_date, reason FROM opd.leave "
                + "WHERE to_date >= ? AND cancelled_at IS NULL ORDER BY from_date, id",
            (rs, i) -> new LeaveRow(rs.getLong("id"), rs.getLong("doctor_id"), rs.getDate("from_date").toLocalDate(),
                rs.getDate("to_date").toLocalDate(), rs.getString("reason")),
            monday);

        List<DoctorRow> doctors = jdbc.query("SELECT id, user_id, title, room, registration_number, active "
                + "FROM opd.doctor_profile ORDER BY room NULLS LAST, id",
            (rs, i) -> new DoctorRow(rs.getLong("id"), rs.getLong("user_id"), rs.getString("title"),
                rs.getString("room"), rs.getString("registration_number"), rs.getBoolean("active")));
        Map<Long, String> names = users.names(doctors.stream().map(DoctorRow::userId).toList());
        Map<Long, String> doctorNames = new HashMap<>();
        doctors.forEach(d -> doctorNames.put(d.id(), names.get(d.userId())));

        List<WeekSchedule.Doctor> rows = doctors.stream().filter(DoctorRow::active)
            .map(d -> new WeekSchedule.Doctor(d.id(), doctorNames.get(d.id()), d.title(), d.room(),
                d.registrationNumber(), IntStream.range(0, DAYS).mapToObj(offset -> {
                    LocalDate date = monday.plusDays(offset);
                    return new WeekSchedule.Day(date, leave.stream().anyMatch(l -> l.covers(d.id(), date)),
                        booked.getOrDefault(d.id(), Map.of()).getOrDefault(date, 0),
                        sessions.getOrDefault(d.id(), Map.of()).getOrDefault(offset + 1, List.of()));
                }).toList()))
            .toList();
        List<WeekSchedule.Leave> upcoming = leave.stream().filter(l -> !l.to().isBefore(today))
            .map(l -> new WeekSchedule.Leave(l.id(), l.doctorId(), doctorNames.get(l.doctorId()), l.from(), l.to(),
                l.reason(), toMove(l.doctorId(), l.from(), l.to())))
            .toList();
        return new WeekSchedule(monday, today, rows, upcoming);
    }

    /**
     * Adds a weekly session. A removed session with the same start time is brought back with the new end.
     *
     * @throws DoctorConflictException when it overlaps an active session of that day
     */
    @Transactional
    public SessionView addSession(long doctorId, SessionRequest request, String userId) {
        LocalTime start = request.start().truncatedTo(ChronoUnit.MINUTES);
        LocalTime end = request.end().truncatedTo(ChronoUnit.MINUTES);
        if (!end.isAfter(start)) {
            throw invalid("end", "EndNotAfterStart");
        }
        lockDoctor(doctorId);
        Boolean overlaps = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM opd.schedule WHERE active "
                + "AND doctor_id = ? AND weekday = ? AND start_time < ? AND end_time > ?)", Boolean.class,
            doctorId, request.weekday(), Time.valueOf(end), Time.valueOf(start));
        if (Boolean.TRUE.equals(overlaps)) {
            throw new DoctorConflictException("The session overlaps another one");
        }
        Long id = jdbc.queryForObject("INSERT INTO opd.schedule (doctor_id, weekday, start_time, end_time) "
                + "VALUES (?, ?, ?, ?) ON CONFLICT (doctor_id, weekday, start_time) DO UPDATE SET active = true, "
                + "end_time = excluded.end_time, lock_version = opd.schedule.lock_version + 1 RETURNING id",
            Long.class, doctorId, request.weekday(), Time.valueOf(start), Time.valueOf(end));
        record(userId, "SCHEDULE_ADDED", "schedule", id, doctorId);
        return new SessionView(id, start, end);
    }

    /** Removing a session that is already removed changes nothing. */
    @Transactional
    public void removeSession(long sessionId, String userId) {
        Long doctorId = jdbc.queryForList("SELECT doctor_id FROM opd.schedule WHERE id = ?", Long.class, sessionId)
            .stream().findFirst().orElseThrow(DoctorNotFoundException::new);
        if (jdbc.update("UPDATE opd.schedule SET active = false, lock_version = lock_version + 1 "
                + "WHERE id = ? AND active", sessionId) == 1) {
            record(userId, "SCHEDULE_REMOVED", "schedule", sessionId, doctorId);
        }
    }

    @Transactional
    public LeaveResult addLeave(long doctorId, LeaveRequest request, String userId) {
        if (request.from().isBefore(today())) {
            throw invalid("from", "PastDate");
        }
        if (request.to().isBefore(request.from())) {
            throw invalid("to", "EndBeforeStart");
        }
        lockDoctor(doctorId);
        Long id = jdbc.queryForObject("INSERT INTO opd.leave (doctor_id, from_date, to_date, reason) "
                + "VALUES (?, ?, ?, ?) RETURNING id", Long.class, doctorId, Date.valueOf(request.from()),
            Date.valueOf(request.to()), request.reason().strip());
        record(userId, "LEAVE_ADDED", "leave", id, doctorId);
        return new LeaveResult(id, toMove(doctorId, request.from(), request.to()));
    }

    /**
     * Cancels leave entered by mistake. The row is kept; cancelling it again changes nothing.
     *
     * @throws InvalidInputException when the leave has already ended
     */
    @Transactional
    public void cancelLeave(long leaveId, String userId) {
        long doctorId = jdbc.queryForList("SELECT doctor_id FROM opd.leave WHERE id = ?", Long.class, leaveId)
            .stream().findFirst().orElseThrow(DoctorNotFoundException::new);
        lockDoctor(doctorId);
        LocalDate to = jdbc.queryForObject("SELECT to_date FROM opd.leave WHERE id = ?", Date.class, leaveId)
            .toLocalDate();
        if (to.isBefore(today())) {
            throw invalid("leaveId", "PastDate");
        }
        if (jdbc.update("UPDATE opd.leave SET cancelled_at = ?, lock_version = lock_version + 1 "
                + "WHERE id = ? AND cancelled_at IS NULL", Timestamp.from(clock.instant()), leaveId) == 1) {
            record(userId, "LEAVE_CANCELLED", "leave", leaveId, doctorId);
        }
    }

    /**
     * Free start times for a day, in token slots inside that weekday's sessions. None on leave or for an inactive
     * doctor; a time is taken by any appointment starting inside it that is not cancelled or a no-show.
     *
     * @throws InvalidInputException when the hospital has not set the slot length
     */
    @Transactional(readOnly = true)
    public List<LocalTime> slots(long doctorId, LocalDate date) {
        boolean active = jdbc.queryForList("SELECT active FROM opd.doctor_profile WHERE id = ?", Boolean.class,
            doctorId).stream().findFirst().orElseThrow(DoctorNotFoundException::new);
        int length = settings.integer(SettingKeys.LIMITS_TOKEN_SLOT).filter(minutes -> minutes > 0)
            .orElseThrow(() -> invalid("tokenSlot", "NotSet"));
        Boolean onLeave = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM opd.leave WHERE doctor_id = ? "
            + "AND cancelled_at IS NULL AND ? BETWEEN from_date AND to_date)", Boolean.class, doctorId, Date.valueOf(date));
        if (!active || Boolean.TRUE.equals(onLeave) || date.isBefore(today())) {
            return List.of();
        }
        List<Instant> taken = jdbc.query("SELECT starts_at FROM opd.appointment WHERE doctor_id = ? "
                + "AND (starts_at AT TIME ZONE ?)::date = ? AND status NOT IN ('CANCELLED', 'NO_SHOW')",
            (rs, i) -> rs.getTimestamp("starts_at").toInstant(), doctorId, zone(), Date.valueOf(date));
        List<Integer> takenMinutes = taken.stream()
            .map(at -> minuteOfDay(LocalTime.ofInstant(at, NumberSequenceService.HOSPITAL_ZONE)))
            .toList();
        Instant now = clock.instant();
        return jdbc.query("SELECT start_time, end_time FROM opd.schedule WHERE active AND doctor_id = ? "
                    + "AND weekday = ? ORDER BY start_time",
                (rs, i) -> new LocalTime[] {rs.getTime("start_time").toLocalTime(),
                    rs.getTime("end_time").toLocalTime()},
                doctorId, date.getDayOfWeek().getValue())
            .stream()
            // Minutes of the day, so that stepping never wraps round midnight.
            .flatMap(session -> Stream.iterate(minuteOfDay(session[0]),
                from -> from + length <= minuteOfDay(session[1]), from -> from + length))
            .filter(from -> takenMinutes.stream().noneMatch(minute -> minute >= from && minute < from + length))
            .map(from -> LocalTime.of(from / MINUTES_PER_HOUR, from % MINUTES_PER_HOUR))
            .filter(slot -> date.atTime(slot).atZone(NumberSequenceService.HOSPITAL_ZONE).toInstant().isAfter(now))
            .toList();
    }

    /** Booked appointments from now on inside the leave, today included. */
    private int toMove(long doctorId, LocalDate from, LocalDate to) {
        return jdbc.queryForObject("SELECT count(*) FROM opd.appointment WHERE doctor_id = ? AND status = 'BOOKED' "
                + "AND starts_at >= ? AND (starts_at AT TIME ZONE ?)::date BETWEEN ? AND ?", Integer.class,
            doctorId, Timestamp.from(clock.instant()), zone(), Date.valueOf(from), Date.valueOf(to));
    }

    /** One change at a time per doctor, so two clicks cannot add overlapping sessions. */
    private void lockDoctor(long doctorId) {
        if (jdbc.queryForList("SELECT id FROM opd.doctor_profile WHERE id = ? FOR NO KEY UPDATE", Long.class,
                doctorId).isEmpty()) {
            throw new DoctorNotFoundException();
        }
    }

    private void record(String userId, String action, String entity, long id, long doctorId) {
        audit.record(new AuditEvent(userId, null, null, action, entity, String.valueOf(id), null, null,
            Map.of("doctorId", String.valueOf(doctorId))));
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
    }

    private static String zone() {
        return NumberSequenceService.HOSPITAL_ZONE.getId();
    }

    private static int minuteOfDay(LocalTime time) {
        return time.getHour() * MINUTES_PER_HOUR + time.getMinute();
    }

    private record DoctorRow(long id, long userId, String title, String room, String registrationNumber,
            boolean active) {
    }

    private record LeaveRow(long id, long doctorId, LocalDate from, LocalDate to, String reason) {

        boolean covers(long doctor, LocalDate date) {
            return doctorId == doctor && !date.isBefore(from) && !date.isAfter(to);
        }
    }
}
