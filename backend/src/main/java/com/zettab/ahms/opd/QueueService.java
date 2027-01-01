package com.zettab.ahms.opd;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.patient.PatientBrief;
import com.zettab.ahms.patient.PatientName;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.patient.PatientViewLog;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Today's queues, one per doctor. Paying and non-paying patients are ordered the same way: a booked patient whose time
 * has come and who was not late goes first, otherwise the earliest arrival. Audit rows carry ids and token numbers.
 */
@Service
public class QueueService {

    private static final String ENTITY = "queue_token";
    /** The waiting-room screen shows this many tokens after the current one (AHMS-89). */
    private static final int DISPLAY_NEXT = 3;
    private static final String TOKENS = "SELECT t.id, t.token_no, t.doctor_id, t.status, t.arrived_at, t.slot_at, t.seen_at, "
        + "v.patient_id, v.visit_type, v.status AS visit_status FROM opd.queue_token t "
        + "JOIN opd.visit v ON v.id = t.visit_id WHERE t.token_date = ? ";

    private final JdbcTemplate jdbc;
    private final VisitService visits;
    private final PatientRecordService patients;
    private final NumberSequenceService numbers;
    private final SettingsService settings;
    private final AuditService audit;
    private final PatientViewLog views;
    private final Clock clock;

    QueueService(JdbcTemplate jdbc, VisitService visits, PatientRecordService patients,
            NumberSequenceService numbers, SettingsService settings, AuditService audit,
            PatientViewLog views, Clock clock) {
        this.jdbc = jdbc;
        this.visits = visits;
        this.patients = patients;
        this.numbers = numbers;
        this.settings = settings;
        this.audit = audit;
        this.views = views;
        this.clock = clock;
    }

    /** A visit and a W token for a patient who came without an appointment. See {@link VisitService#walkIn}. */
    @Transactional
    public QueueTicket walkIn(long patientId, long doctorId, PayerType type, String reason, String userId) {
        return issue(visits.walkIn(patientId, doctorId, type, reason, userId), userId);
    }

    /**
     * A walk-in entered offline: the visit and token keep the time it happened and the token number the computer
     * printed. The caller checks that the number is that computer's and still free.
     */
    @Transactional
    public QueueTicket walkInOffline(long patientId, long doctorId, PayerType type, String reason, String tokenNo,
            Instant arrivedAt, String userId) {
        LocalDate day = LocalDate.ofInstant(arrivedAt, NumberSequenceService.HOSPITAL_ZONE);
        return issue(visits.walkInOn(day, patientId, doctorId, type, reason, userId), tokenNo, arrivedAt, userId);
    }

    /** Checks in today's booked appointment with the patient's usual type and issues an A token. */
    @Transactional
    public QueueTicket checkIn(long appointmentId, String userId) {
        return issue(visits.checkIn(appointmentId, null, null, userId), userId);
    }

    @Transactional(readOnly = true)
    public QueueTicket ticket(long tokenId) {
        return jdbc.query("SELECT t.id, t.token_no, d.room, t.token_date, t.created_at FROM opd.queue_token t "
                + "JOIN opd.doctor_profile d ON d.id = t.doctor_id WHERE t.id = ?",
            (rs, i) -> new QueueTicket(rs.getLong("id"), rs.getString("token_no"), rs.getString("room"),
                rs.getDate("token_date").toLocalDate(), rs.getTimestamp("created_at").toInstant()), tokenId)
            .stream().findFirst().orElseThrow(VisitNotFoundException::new);
    }

    @Transactional(readOnly = true)
    public QueueBoard board() {
        List<Token> tokens = jdbc.query(TOKENS, this::map, today());
        List<Booked> booked = jdbc.query("SELECT id, patient_id, doctor_id, starts_at FROM opd.appointment "
                + "WHERE status = 'BOOKED' AND (starts_at AT TIME ZONE ?)::date = ? ORDER BY starts_at, id",
            (rs, i) -> new Booked(rs.getLong("id"), rs.getLong("patient_id"), rs.getLong("doctor_id"),
                rs.getTimestamp("starts_at").toInstant()),
            NumberSequenceService.HOSPITAL_ZONE.getId(), today());
        Map<Long, PatientName> names = patients.names(Stream.concat(tokens.stream().map(Token::patientId),
            booked.stream().map(Booked::patientId)).distinct().toList());
        Map<Long, Doctor> doctors = doctors();
        List<QueueRoom> rooms = doctors.values().stream()
            .map(d -> room(d, tokens, names))
            .filter(r -> r.current() != null || !r.waiting().isEmpty())
            .toList();
        List<BookedEntry> expected = booked.stream()
            .map(b -> new BookedEntry(b.id(), b.doctorId(), doctors.get(b.doctorId()).room(),
                names.get(b.patientId()).pid(), names.get(b.patientId()).name(), b.startsAt()))
            .toList();
        return new QueueBoard(rooms, expected);
    }

    @Transactional(readOnly = true)
    public List<DisplayRoom> display() {
        List<Token> tokens = jdbc.query(TOKENS, this::map, today());
        return doctors().values().stream()
            .map(d -> new DisplayRoom(d.id(), d.room(), d.title(),
                current(d.id(), tokens).map(Token::tokenNo).orElse(null),
                waiting(d.id(), tokens).stream().limit(DISPLAY_NEXT).map(Token::tokenNo).toList()))
            .filter(r -> r.current() != null || !r.next().isEmpty())
            .toList();
    }

    /**
     * Marks the current patient as seen and calls the next one, if any. The visit is not completed here.
     *
     * @param currentTokenId the token the caller sees as current, or null for none
     * @throws VisitConflictException when somebody else has already moved the queue on
     */
    @Transactional
    public QueueRoom callNext(long doctorId, Long currentTokenId, String userId) {
        // One caller at a time per doctor, so two clicks cannot call two patients.
        if (jdbc.queryForList("SELECT id FROM opd.doctor_profile WHERE id = ? FOR UPDATE", Long.class, doctorId)
                .isEmpty()) {
            throw new VisitNotFoundException();
        }
        List<Token> tokens = jdbc.query(TOKENS + "AND t.doctor_id = ?", this::map, today(), doctorId);
        Token current = current(doctorId, tokens).orElse(null);
        if (!Objects.equals(current == null ? null : current.id(), currentTokenId)) {
            throw new VisitConflictException("The queue has already moved on");
        }
        Timestamp now = Timestamp.from(clock.instant());
        if (current != null) {
            jdbc.update("UPDATE opd.queue_token SET status = 'SEEN', seen_at = ? WHERE id = ?", now, current.id());
            record(userId, "QUEUE_SEEN", current.id(), current.tokenNo());
        }
        waiting(doctorId, tokens).stream().findFirst().ifPresent(next -> {
            jdbc.update("UPDATE opd.queue_token SET status = 'CALLED', called_at = ? WHERE id = ?", now, next.id());
            jdbc.update("UPDATE opd.visit SET status = 'IN_CONSULTATION', lock_version = lock_version + 1 "
                + "WHERE status = 'OPEN' AND id = (SELECT visit_id FROM opd.queue_token WHERE id = ?)", next.id());
            record(userId, "QUEUE_CALLED", next.id(), next.tokenNo());
        });
        List<Token> after = jdbc.query(TOKENS + "AND t.doctor_id = ?", this::map, today(), doctorId);
        return room(doctors().get(doctorId), after,
            patients.names(after.stream().map(Token::patientId).distinct().toList()));
    }

    /** The signed-in user's own queue for today (AHMS-139). Empty, with no doctor id, without a doctor profile. */
    @Transactional
    public MyQueue mine(String userId, String ip) {
        Doctor doctor = doctorOf(userId).orElse(null);
        if (doctor == null) {
            return new MyQueue(null, null, null, List.of(), List.of(), List.of());
        }
        List<Token> tokens = jdbc.query(TOKENS + "AND t.doctor_id = ?", this::map, today(), doctor.id());
        List<Arrival> booked = arrivals(doctor.id());
        Map<Long, PatientBrief> briefs = patients.briefs(Stream.concat(tokens.stream().map(Token::patientId),
            booked.stream().map(Arrival::patientId)).distinct().toList());
        MyQueue queue = new MyQueue(doctor.id(), doctor.room(),
            current(doctor.id(), tokens).map(t -> mineEntry(t, t.arrivedAt(), briefs)).orElse(null),
            waiting(doctor.id(), tokens).stream().map(t -> mineEntry(t, t.arrivedAt(), briefs)).toList(),
            booked.stream().map(b -> {
                PatientBrief p = briefs.get(b.patientId());
                // Without a type chosen at booking, check-in takes the patient's usual one.
                PayerType type = PayerType.valueOf(b.visitType() == null ? p.patientType() : b.visitType());
                return mineEntry(null, b.id(), null, b.patientId(), p, b.startsAt(), type);
            }).toList(),
            tokens.stream().filter(t -> t.status().equals("SEEN"))
                .sorted(Comparator.comparing(Token::seenAt).thenComparingLong(Token::id))
                .map(t -> mineEntry(t, t.seenAt(), briefs))
                .toList());
        views.record("my-queue", userId, ip, Stream.of(Stream.ofNullable(queue.current()), queue.waiting().stream(),
            queue.toArrive().stream(), queue.seen().stream()).flatMap(rows -> rows)
            .map(MyQueueEntry::patientId).toList());
        return queue;
    }

    /** The figures of {@link #mine} without any patient data. */
    @Transactional(readOnly = true)
    public MyQueueCounts counts(String userId) {
        Doctor doctor = doctorOf(userId).orElse(null);
        if (doctor == null) {
            return new MyQueueCounts(null, 0, 0, 0);
        }
        List<Token> tokens = jdbc.query(TOKENS + "AND t.doctor_id = ?", this::map, today(), doctor.id());
        int waiting = waiting(doctor.id(), tokens).size();
        int seen = (int) tokens.stream().filter(t -> t.status().equals("SEEN")).count();
        int current = current(doctor.id(), tokens).isPresent() ? 1 : 0;
        return new MyQueueCounts(doctor.id(), current + waiting + arrivals(doctor.id()).size() + seen, waiting, seen);
    }

    /**
     * {@link #callNext} on the signed-in user's own queue.
     *
     * @throws DoctorNotFoundException when the account has no doctor profile
     */
    @Transactional
    public MyQueue callMine(Long currentTokenId, String userId, String ip) {
        Doctor doctor = doctorOf(userId).orElseThrow(DoctorNotFoundException::new);
        callNext(doctor.id(), currentTokenId, userId);
        return mine(userId, ip);
    }

    /** Today's bookings of one doctor that have not been checked in. */
    private List<Arrival> arrivals(long doctorId) {
        return jdbc.query("SELECT id, patient_id, starts_at, visit_type FROM opd.appointment "
                + "WHERE status = 'BOOKED' AND doctor_id = ? AND (starts_at AT TIME ZONE ?)::date = ? "
                + "ORDER BY starts_at, id",
            (rs, i) -> new Arrival(rs.getLong("id"), rs.getLong("patient_id"),
                rs.getTimestamp("starts_at").toInstant(), rs.getString("visit_type")),
            doctorId, NumberSequenceService.HOSPITAL_ZONE.getId(), today());
    }

    private Optional<Doctor> doctorOf(String userId) {
        return jdbc.query("SELECT id, room, title FROM opd.doctor_profile WHERE user_id = ?",
            (rs, i) -> new Doctor(rs.getLong("id"), rs.getString("room"), rs.getString("title")),
            Long.parseLong(userId)).stream().findFirst();
    }

    private static MyQueueEntry mineEntry(Token token, Instant time, Map<Long, PatientBrief> briefs) {
        return mineEntry(token.id(), null, token.tokenNo(), token.patientId(), briefs.get(token.patientId()), time,
            token.visitType());
    }

    private static MyQueueEntry mineEntry(Long tokenId, Long appointmentId, String tokenNo, long patientId,
            PatientBrief p, Instant time, PayerType type) {
        return new MyQueueEntry(tokenId, appointmentId, tokenNo, patientId, p.pid(), p.name(), p.sexCode(), p.age(),
            time, type, p.allergyStatus(), p.allergies());
    }

    private QueueTicket issue(Visit visit, String userId) {
        String tokenNo = numbers.next(visit.source() == VisitSource.APPOINTMENT ? "APPOINTMENT_TOKEN"
            : "WALKIN_TOKEN");
        return issue(visit, tokenNo, clock.instant(), userId);
    }

    private QueueTicket issue(Visit visit, String tokenNo, Instant arrivedAt, String userId) {
        Instant slot = visit.appointmentId() == null ? null
            : jdbc.queryForObject("SELECT starts_at FROM opd.appointment WHERE id = ?", Timestamp.class,
                visit.appointmentId()).toInstant();
        Long id = jdbc.queryForObject("INSERT INTO opd.queue_token (visit_id, doctor_id, token_no, token_date, "
                + "arrived_at, slot_at) VALUES (?, ?, ?, ?, ?, ?) RETURNING id", Long.class,
            visit.id(), visit.doctorId(), tokenNo, visit.visitDate(), Timestamp.from(arrivedAt),
            slot == null ? null : Timestamp.from(slot));
        record(userId, "QUEUE_TOKEN_ISSUED", id, tokenNo);
        return ticket(id);
    }

    private QueueRoom room(Doctor doctor, List<Token> tokens, Map<Long, PatientName> names) {
        return new QueueRoom(doctor.id(), doctor.room(), doctor.title(),
            current(doctor.id(), tokens).map(t -> entry(t, names)).orElse(null),
            waiting(doctor.id(), tokens).stream().map(t -> entry(t, names)).toList());
    }

    private QueueEntry entry(Token token, Map<Long, PatientName> names) {
        PatientName name = names.get(token.patientId());
        return new QueueEntry(token.id(), token.tokenNo(), token.patientId(), name.pid(), name.name(),
            token.visitType(), isLate(token));
    }

    private static Optional<Token> current(long doctorId, List<Token> tokens) {
        return tokens.stream().filter(t -> t.doctorId() == doctorId && t.status().equals("CALLED")).findFirst();
    }

    /** Waiting patients in calling order. A visit finished elsewhere no longer waits. */
    private List<Token> waiting(long doctorId, List<Token> tokens) {
        Instant now = clock.instant();
        Comparator<Token> order = Comparator.<Token, Boolean>comparing(t -> !isDue(t, now))
            .thenComparing(t -> isDue(t, now) ? t.slotAt() : t.arrivedAt())
            .thenComparingLong(Token::id);
        return tokens.stream()
            .filter(t -> t.doctorId() == doctorId && t.status().equals("WAITING") && !t.visitFinished())
            .sorted(order)
            .toList();
    }

    private boolean isDue(Token token, Instant now) {
        return token.slotAt() != null && !token.slotAt().isAfter(now) && !isLate(token);
    }

    private boolean isLate(Token token) {
        if (token.slotAt() == null) {
            return false;
        }
        return settings.integer(SettingKeys.LIMITS_LATE_ARRIVAL)
            .map(minutes -> !token.arrivedAt().isBefore(token.slotAt().plus(Duration.ofMinutes(minutes)))
                && token.arrivedAt().isAfter(token.slotAt()))
            .orElse(false);
    }

    /** Doctors by room, so the board keeps a steady order. */
    private Map<Long, Doctor> doctors() {
        Map<Long, Doctor> doctors = new LinkedHashMap<>();
        jdbc.query("SELECT id, room, title FROM opd.doctor_profile ORDER BY room NULLS LAST, id", rs -> {
            doctors.put(rs.getLong("id"),
                new Doctor(rs.getLong("id"), rs.getString("room"), rs.getString("title")));
        });
        return doctors;
    }

    private Token map(ResultSet rs, int row) throws SQLException {
        Timestamp slot = rs.getTimestamp("slot_at");
        Timestamp seen = rs.getTimestamp("seen_at");
        String visitStatus = rs.getString("visit_status");
        return new Token(rs.getLong("id"), rs.getString("token_no"), rs.getLong("doctor_id"), rs.getString("status"),
            rs.getTimestamp("arrived_at").toInstant(), slot == null ? null : slot.toInstant(),
            seen == null ? null : seen.toInstant(),
            rs.getLong("patient_id"), PayerType.valueOf(rs.getString("visit_type")),
            visitStatus.equals(VisitStatus.COMPLETED.name()) || visitStatus.equals(VisitStatus.BILLED.name()));
    }

    private void record(String userId, String action, long tokenId, String tokenNo) {
        audit.record(new AuditEvent(userId, null, null, action, ENTITY, String.valueOf(tokenId), null, null,
            Map.of("tokenNo", tokenNo)));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
    }

    private record Token(long id, String tokenNo, long doctorId, String status, Instant arrivedAt, Instant slotAt,
            Instant seenAt, long patientId, PayerType visitType, boolean visitFinished) {
    }

    private record Booked(long id, long patientId, long doctorId, Instant startsAt) {
    }

    private record Arrival(long id, long patientId, Instant startsAt, String visitType) {
    }

    private record Doctor(long id, String room, String title) {
    }
}
