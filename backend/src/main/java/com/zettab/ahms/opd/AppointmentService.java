package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.UserNameService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.patient.PatientName;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.refdata.RefItem;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Booking and changing appointments, and the calendar. Only a slot that {@link ScheduleService#slots} offers can be
 * taken. Only a booked appointment can change. Audit rows carry ids and codes only.
 */
@Service
public class AppointmentService {

    /** How much the calendar shows. */
    enum Span { DAY, WEEK }

    private static final int DAYS = 7;
    private static final String CANCEL_REASONS = "appointment_cancel_reason";

    private final JdbcTemplate jdbc;
    private final ScheduleService schedules;
    private final PatientRecordService patients;
    private final ReferenceDataService referenceData;
    private final UserNameService users;
    private final AuditService audit;
    private final Clock clock;

    AppointmentService(JdbcTemplate jdbc, ScheduleService schedules, PatientRecordService patients,
            ReferenceDataService referenceData, UserNameService users, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.schedules = schedules;
        this.patients = patients;
        this.referenceData = referenceData;
        this.users = users;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public BookedAppointment book(BookingRequest request, String userId) {
        PayerType usual = patients.activeDefaultType(request.patientId()).map(PayerType::valueOf)
            .orElseThrow(() -> invalid("patientId", "Unknown"));
        PayerType type = request.visitType() == usual ? null : request.visitType();
        if (type != null && (request.typeReason() == null || request.typeReason().isBlank())) {
            throw invalid("typeReason", "Required");
        }
        Timestamp start = freeSlot(request.doctorId(), request.date(), request.time());
        Long id = jdbc.queryForObject("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, reason, "
                + "visit_type, type_change_reason, created_by) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id",
            Long.class, request.patientId(), request.doctorId(), start, stripped(request.reason()),
            type == null ? null : type.name(), type == null ? null : request.typeReason().strip(), userId);
        record(userId, "APPOINTMENT_BOOKED", id, Map.of("doctorId", String.valueOf(request.doctorId())));
        return new BookedAppointment(id);
    }

    @Transactional
    public void reschedule(long id, RescheduleRequest request, String userId) {
        lockBooked(id);
        Timestamp start = freeSlot(request.doctorId(), request.date(), request.time());
        jdbc.update("UPDATE opd.appointment SET doctor_id = ?, starts_at = ?, lock_version = lock_version + 1 "
            + "WHERE id = ?", request.doctorId(), start, id);
        record(userId, "APPOINTMENT_RESCHEDULED", id, Map.of("doctorId", String.valueOf(request.doctorId())));
    }

    @Transactional
    public void cancel(long id, CancelRequest request, String userId) {
        lockBooked(id);
        boolean listed = referenceData.find(CANCEL_REASONS).stream().flatMap(list -> list.items().stream())
            .filter(RefItem::active).anyMatch(item -> item.code().equals(request.reasonCode()));
        if (!listed) {
            throw invalid("reasonCode", "Unknown");
        }
        jdbc.update("UPDATE opd.appointment SET status = 'CANCELLED', cancel_reason_code = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?", request.reasonCode(), id);
        record(userId, "APPOINTMENT_CANCELLED", id, Map.of("reasonCode", request.reasonCode()));
    }

    /** For today's appointment only: an earlier one was never marked, a later one has not been missed. */
    @Transactional
    public void noShow(long id, String userId) {
        if (!lockBooked(id).equals(today())) {
            throw new VisitConflictException("Only today's appointment can be marked as a no-show");
        }
        jdbc.update("UPDATE opd.appointment SET status = 'NO_SHOW', lock_version = lock_version + 1 WHERE id = ?",
            id);
        record(userId, "APPOINTMENT_NO_SHOW", id, Map.of());
    }

    /**
     * A day with a column per active doctor (and per doctor who has an appointment that day), or the week of one
     * doctor, Monday to Sunday.
     */
    @Transactional(readOnly = true)
    public CalendarView calendar(LocalDate date, Span view, Long doctorId) {
        if (view == Span.WEEK && doctorId == null) {
            throw invalid("doctorId", "Required");
        }
        LocalDate from = view == Span.WEEK ? date.minusDays(date.getDayOfWeek().getValue() - 1L) : date;
        LocalDate to = view == Span.WEEK ? from.plusDays(DAYS - 1L) : date;

        List<Row> rows = jdbc.query("SELECT id, doctor_id, patient_id, starts_at, "
                + "(starts_at AT TIME ZONE ?)::date AS day, visit_type, status, reason FROM opd.appointment "
                + "WHERE (starts_at AT TIME ZONE ?)::date BETWEEN ? AND ? ORDER BY starts_at, id",
            (rs, i) -> new Row(rs.getLong("id"), rs.getLong("doctor_id"), rs.getLong("patient_id"),
                rs.getDate("day").toLocalDate(),
                LocalTime.ofInstant(rs.getTimestamp("starts_at").toInstant(), NumberSequenceService.HOSPITAL_ZONE),
                rs.getString("visit_type"), rs.getString("status"), rs.getString("reason")),
            zone(), zone(), Date.valueOf(from), Date.valueOf(to));

        List<DoctorRow> all = jdbc.query("SELECT id, user_id, title, room, active FROM opd.doctor_profile "
                + "ORDER BY room NULLS LAST, id",
            (rs, i) -> new DoctorRow(rs.getLong("id"), rs.getLong("user_id"), rs.getString("title"),
                rs.getString("room"), rs.getBoolean("active")));
        List<DoctorRow> listed = all.stream()
            .filter(d -> d.active() || Long.valueOf(d.id()).equals(doctorId) || rows.stream().anyMatch(r -> r.doctorId() == d.id()))
            .toList();
        Map<Long, String> names = users.names(listed.stream().map(DoctorRow::userId).toList());
        List<CalendarView.Doctor> doctors = listed.stream()
            .map(d -> new CalendarView.Doctor(d.id(), names.get(d.userId()), d.title(), d.room()))
            .toList();

        List<Long> shown = doctorId == null ? listed.stream().map(DoctorRow::id).toList() : List.of(doctorId);
        List<Long> patientIds = rows.stream().filter(r -> shown.contains(r.doctorId())).map(Row::patientId)
            .distinct().toList();
        Map<Long, PatientName> patientNames = patients.names(patientIds);
        Map<Long, String> usualTypes = patients.defaultTypes(patientIds);

        List<CalendarView.Column> columns = new ArrayList<>();
        for (long doctor : shown) {
            IntStream.range(0, (int) ChronoUnit.DAYS.between(from, to) + 1).mapToObj(from::plusDays)
                .forEach(day -> columns.add(column(doctor, day, rows.stream()
                    .filter(r -> r.doctorId() == doctor && r.day().equals(day))
                    .map(r -> new CalendarView.Entry(r.id(), r.time(), r.patientId(),
                        patientNames.get(r.patientId()).pid(), patientNames.get(r.patientId()).name(),
                        PayerType.valueOf(r.visitType() != null ? r.visitType() : usualTypes.get(r.patientId())),
                        r.status(), r.reason()))
                    .toList())));
        }
        return new CalendarView(today(), doctors, columns);
    }

    private CalendarView.Column column(long doctorId, LocalDate date, List<CalendarView.Entry> appointments) {
        // Refuses an unknown doctor before anything else is read for one.
        List<LocalTime> free = schedules.slots(doctorId, date);
        Boolean onLeave = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM opd.leave WHERE doctor_id = ? "
            + "AND cancelled_at IS NULL AND ? BETWEEN from_date AND to_date)", Boolean.class, doctorId, Date.valueOf(date));
        List<CalendarView.Session> sessions = jdbc.query("SELECT start_time, end_time FROM opd.schedule "
                + "WHERE active AND doctor_id = ? AND weekday = ? ORDER BY start_time",
            (rs, i) -> new CalendarView.Session(rs.getTime("start_time").toLocalTime(),
                rs.getTime("end_time").toLocalTime()),
            doctorId, date.getDayOfWeek().getValue());
        return new CalendarView.Column(doctorId, date, Boolean.TRUE.equals(onLeave), sessions, free, appointments);
    }

    /** The doctor row is locked first, so that two computers cannot both take the slot. */
    private Timestamp freeSlot(long doctorId, LocalDate date, LocalTime time) {
        if (jdbc.queryForList("SELECT id FROM opd.doctor_profile WHERE id = ? FOR NO KEY UPDATE", Long.class,
                doctorId).isEmpty()) {
            throw invalid("doctorId", "Unknown");
        }
        if (!schedules.slots(doctorId, date).contains(time)) {
            throw invalid("time", "NotFree");
        }
        return Timestamp.from(date.atTime(time).atZone(NumberSequenceService.HOSPITAL_ZONE).toInstant());
    }

    /** Locks a booked appointment and answers its day. */
    private LocalDate lockBooked(long id) {
        Locked locked = jdbc.query("SELECT status, (starts_at AT TIME ZONE ?)::date AS day FROM opd.appointment "
                + "WHERE id = ? FOR UPDATE",
            (rs, i) -> new Locked(rs.getString("status"), rs.getDate("day").toLocalDate()), zone(), id)
            .stream().findFirst().orElseThrow(AppointmentNotFoundException::new);
        if (!locked.status().equals("BOOKED")) {
            throw new VisitConflictException("Only a booked appointment can change");
        }
        return locked.day();
    }

    private void record(String userId, String action, long id, Map<String, String> details) {
        audit.record(new AuditEvent(userId, null, null, action, "appointment", String.valueOf(id), null, null,
            details));
    }

    private static String stripped(String text) {
        return text == null || text.isBlank() ? null : text.strip();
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

    private record Row(long id, long doctorId, long patientId, LocalDate day, LocalTime time, String visitType,
            String status, String reason) {
    }

    private record DoctorRow(long id, long userId, String title, String room, boolean active) {
    }

    private record Locked(String status, LocalDate day) {
    }
}
