package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.identity.UserNameService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.patient.PatientName;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.sync.ChangeRejectedException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Walk-in check-in and today's visits (AHMS-100). A doctor is on duty when they are active, have a weekly session
 * today and no leave covers today. The visit and token themselves come from {@link QueueService#walkIn}.
 */
@Service
public class WalkInService {

    /** Each doctor with today's session hours (null without one), leave and waiting count. */
    private static final String DOCTORS = "SELECT d.id, d.user_id, d.title, d.room, s.from_time, s.to_time, "
        + "EXISTS (SELECT 1 FROM opd.leave l WHERE l.doctor_id = d.id AND l.cancelled_at IS NULL "
        + "AND ? BETWEEN l.from_date AND l.to_date) "
        + "AS on_leave, "
        + "(SELECT count(*) FROM opd.queue_token t JOIN opd.visit v ON v.id = t.visit_id WHERE t.doctor_id = d.id "
        + "AND t.token_date = ? AND t.status = 'WAITING' AND v.status NOT IN ('COMPLETED', 'BILLED')) AS waiting "
        + "FROM opd.doctor_profile d LEFT JOIN (SELECT doctor_id, min(start_time) AS from_time, "
        + "max(end_time) AS to_time FROM opd.schedule WHERE active AND weekday = ? GROUP BY doctor_id) s "
        + "ON s.doctor_id = d.id WHERE d.active ORDER BY d.room NULLS LAST, d.id";

    private static final String OFFLINE_TOKEN_PREFIX = "W-";
    private static final Pattern OFFLINE_TOKEN_COUNT = Pattern.compile("\\d{3,6}");

    private final JdbcTemplate jdbc;
    private final QueueService queue;
    private final PatientRecordService patients;
    private final UserNameService users;
    private final SettingsService settings;
    private final Clock clock;

    WalkInService(JdbcTemplate jdbc, QueueService queue, PatientRecordService patients, UserNameService users,
            SettingsService settings, Clock clock) {
        this.jdbc = jdbc;
        this.queue = queue;
        this.patients = patients;
        this.users = users;
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<DoctorOnDuty> doctors() {
        List<Doctor> doctors = doctorRows();
        Map<Long, String> names = users.names(doctors.stream().map(Doctor::userId).toList());
        return doctors.stream()
            .map(d -> new DoctorOnDuty(d.id(), names.get(d.userId()), d.title(), d.room(), d.from(), d.to(),
                d.onDuty(), d.waiting(), wait(d.waiting())))
            .toList();
    }

    @Transactional(readOnly = true)
    public OfflineDoctors offlineDoctors() {
        List<Doctor> doctors = doctorRows();
        Map<Long, String> names = users.names(doctors.stream().map(Doctor::userId).toList());
        LocalDate today = hospitalToday();
        Map<Long, List<OfflineDoctors.Session>> sessions = new HashMap<>();
        jdbc.query("SELECT doctor_id, weekday, start_time, end_time FROM opd.schedule WHERE active "
            + "ORDER BY weekday, start_time, id", rs -> {
                sessions.computeIfAbsent(rs.getLong("doctor_id"), id -> new ArrayList<>())
                    .add(new OfflineDoctors.Session(rs.getInt("weekday"), rs.getTime("start_time").toLocalTime(),
                        rs.getTime("end_time").toLocalTime()));
            });
        Map<Long, List<OfflineDoctors.Leave>> leave = new HashMap<>();
        jdbc.query("SELECT doctor_id, from_date, to_date FROM opd.leave WHERE to_date >= ? AND cancelled_at IS NULL "
            + "ORDER BY from_date, id",
            rs -> {
                leave.computeIfAbsent(rs.getLong("doctor_id"), id -> new ArrayList<>())
                    .add(new OfflineDoctors.Leave(rs.getDate("from_date").toLocalDate(),
                        rs.getDate("to_date").toLocalDate()));
            }, today);
        return new OfflineDoctors(today, doctors.stream()
            .map(d -> new OfflineDoctors.Doctor(d.id(), names.get(d.userId()), d.title(), d.room(), d.waiting(),
                sessions.getOrDefault(d.id(), List.of()), leave.getOrDefault(d.id(), List.of())))
            .toList());
    }

    @Transactional
    public WalkInResult walkIn(WalkInRequest request, String userId) {
        Doctor doctor = doctorRows().stream()
            .filter(d -> d.id() == request.doctorId() && d.onDuty())
            .findFirst()
            .orElseThrow(() -> new InvalidInputException(List.of(FieldIssue.of("doctorId", "NotOnDuty"))));
        QueueTicket ticket = queue.walkIn(request.patientId(), request.doctorId(), request.visitType(),
            request.reason(), userId);
        storeComplaint(ticket, request.complaint());
        return new WalkInResult(ticket, doctor.waiting(), wait(doctor.waiting()));
    }

    /**
     * A walk-in entered on a computer while offline. Whether the doctor was on duty is not checked again: the patient
     * has already been given the token, so only a doctor who is no longer active refuses it.
     *
     * @throws ChangeRejectedException {@code UNKNOWN_PATIENT}, {@code TOKEN_ALREADY_USED} or
     *                                 {@code OPEN_VISIT_EXISTS}
     * @throws InvalidInputException   a token number that is not this computer's, or an unusable visit
     */
    @Transactional
    public long recordOffline(String pid, long doctorId, PayerType type, String reason, String complaint,
            String tokenNo, String deviceId, Instant arrivedAt, String userId) {
        if (!isOfflineToken(tokenNo, deviceId)) {
            throw new InvalidInputException(List.of(FieldIssue.of("tokenNo", "invalid")));
        }
        long patientId = patients.idOfPid(pid).orElseThrow(() -> new ChangeRejectedException("UNKNOWN_PATIENT"));
        Boolean used = jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM opd.queue_token WHERE token_date = ? AND token_no = ?)", Boolean.class,
            LocalDate.ofInstant(arrivedAt, NumberSequenceService.HOSPITAL_ZONE), tokenNo);
        if (Boolean.TRUE.equals(used)) {
            throw new ChangeRejectedException("TOKEN_ALREADY_USED");
        }
        try {
            QueueTicket ticket = queue.walkInOffline(patientId, doctorId, type, reason, tokenNo, arrivedAt, userId);
            storeComplaint(ticket, complaint);
            return ticket.tokenId();
        } catch (VisitConflictException e) {
            throw new ChangeRejectedException("OPEN_VISIT_EXISTS");
        }
    }

    /** {@code W-REC1-001}: its own series per computer, so two computers offline never give the same number. */
    private static boolean isOfflineToken(String tokenNo, String deviceId) {
        String prefix = OFFLINE_TOKEN_PREFIX + deviceId + "-";
        return tokenNo != null && tokenNo.startsWith(prefix)
            && OFFLINE_TOKEN_COUNT.matcher(tokenNo.substring(prefix.length())).matches();
    }

    private void storeComplaint(QueueTicket ticket, String complaint) {
        if (complaint != null && !complaint.isBlank()) {
            jdbc.update("UPDATE opd.visit SET complaint = ? WHERE id = "
                + "(SELECT visit_id FROM opd.queue_token WHERE id = ?)", complaint.strip(), ticket.tokenId());
        }
    }

    @Transactional(readOnly = true)
    public TodayVisits today() {
        List<Row> rows = jdbc.query("SELECT v.id, v.visit_no, v.patient_id, v.doctor_id, v.visit_type, v.status, "
                + "coalesce(t.arrived_at, v.created_at) AS arrived_at, t.token_no, d.user_id, d.room "
                + "FROM opd.visit v JOIN opd.doctor_profile d ON d.id = v.doctor_id "
                + "LEFT JOIN opd.queue_token t ON t.visit_id = v.id WHERE v.visit_date = ? "
                + "ORDER BY arrived_at, v.id",
            (rs, i) -> new Row(rs.getLong("id"), rs.getString("visit_no"), rs.getLong("patient_id"),
                rs.getLong("doctor_id"), rs.getLong("user_id"), rs.getString("room"),
                PayerType.valueOf(rs.getString("visit_type")), VisitStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("arrived_at"), rs.getString("token_no")),
            hospitalToday());
        Map<Long, PatientName> patientNames = patients.names(rows.stream().map(Row::patientId).distinct().toList());
        Map<Long, String> doctorNames = users.names(rows.stream().map(Row::userId).distinct().toList());
        List<VisitRow> visits = rows.stream().map(r -> {
            PatientName patient = patientNames.get(r.patientId());
            return new VisitRow(r.id(), r.visitNo(), r.arrivedAt().toInstant(), r.tokenNo(), r.patientId(),
                patient.pid(), patient.name(), r.doctorId(), doctorNames.get(r.userId()), r.room(), r.type(),
                status(r.status()), billing(r.type(), r.status()));
        }).toList();
        long paying = visits.stream().filter(v -> v.visitType() == PayerType.PAYING).count();
        long notBilled = visits.stream().filter(v -> v.billing() == VisitRow.Billing.TO_BILL).count();
        return new TodayVisits(new TodayVisits.Summary(visits.size(), paying, visits.size() - paying, notBilled),
            visits);
    }

    private List<Doctor> doctorRows() {
        LocalDate today = hospitalToday();
        return jdbc.query(DOCTORS, (rs, i) -> {
            Time from = rs.getTime("from_time");
            Time to = rs.getTime("to_time");
            LocalTime start = from == null ? null : from.toLocalTime();
            return new Doctor(rs.getLong("id"), rs.getLong("user_id"), rs.getString("title"), rs.getString("room"),
                start, to == null ? null : to.toLocalTime(), start != null && !rs.getBoolean("on_leave"),
                rs.getInt("waiting"));
        }, today, today, today.getDayOfWeek().getValue());
    }

    private Integer wait(int ahead) {
        return settings.integer(SettingKeys.LIMITS_TOKEN_SLOT).map(slot -> ahead * slot).orElse(null);
    }

    private LocalDate hospitalToday() {
        return LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
    }

    private static VisitRow.Status status(VisitStatus status) {
        return switch (status) {
            case OPEN -> VisitRow.Status.WAITING;
            case IN_CONSULTATION -> VisitRow.Status.IN_CONSULTATION;
            case COMPLETED, BILLED -> VisitRow.Status.COMPLETED;
        };
    }

    private static VisitRow.Billing billing(PayerType type, VisitStatus status) {
        if (type == PayerType.NON_PAYING) {
            return VisitRow.Billing.NO_CHARGE;
        }
        return switch (status) {
            case BILLED -> VisitRow.Billing.BILLED;
            case COMPLETED -> VisitRow.Billing.TO_BILL;
            case OPEN, IN_CONSULTATION -> VisitRow.Billing.OPEN;
        };
    }

    private record Doctor(long id, long userId, String title, String room, LocalTime from, LocalTime to,
            boolean onDuty, int waiting) {
    }

    private record Row(long id, String visitNo, long patientId, long doctorId, long userId, String room,
            PayerType type, VisitStatus status, Timestamp arrivedAt, String tokenNo) {
    }
}
