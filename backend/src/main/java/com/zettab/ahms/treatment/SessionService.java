package com.zettab.ahms.treatment;


import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.patient.PatientBrief;
import com.zettab.ahms.patient.PatientName;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The session scheduler (AHMS-65). Double bookings are refused by the exclusion constraints of V059, and the changes of
 * state by its trigger; what depends on settings or the catalogue is checked here.
 */
@Service
public class SessionService {

    private static final String CANCEL_REASONS = "session_cancel_reason";
    private static final String NO_SHOW_REASONS = "session_no_show_reason";
    private static final String BOOKING_LOCK = "treatment.session.booking";
    private static final String NO = "NO";
    /** The constraints of V059 and what each one says about the booking. */
    private static final Map<String, FieldIssue> CLASHES = Map.of(
        "therapy_session_room_no_overlap", FieldIssue.of("roomId", "RoomBusy"),
        "session_therapist_no_overlap", FieldIssue.of("therapistIds", "TherapistBusy"),
        "therapy_session_patient_no_overlap", FieldIssue.of("time", "PatientBusy"));
    private static final String SELECT = "SELECT s.id, s.patient_id, s.therapy_id, t.name_en, t.name_si, t.name_ta, "
        + "t.uses_heat, rec.rule_missed, s.room_id, r.name AS room, s.starts_at, s.duration_minutes, s.buffer_minutes, s.status, s.reason_code, "
        + "ARRAY(SELECT st.therapist_id FROM treatment.session_therapist st WHERE st.session_id = s.id "
        + "ORDER BY st.therapist_id) AS therapists, "
        + "(SELECT v.entitlement_id FROM treatment.treatment_plan_line l JOIN treatment.treatment_plan_version v "
        + "ON v.plan_id = l.plan_id WHERE l.id = s.plan_line_id ORDER BY v.version DESC LIMIT 1) AS entitlement_id "
        + "FROM treatment.therapy_session s JOIN treatment.therapy t ON t.id = s.therapy_id "
        + "JOIN treatment.therapy_room r ON r.id = s.room_id "
        + "LEFT JOIN treatment.session_record rec ON rec.session_id = s.id ";

    private final JdbcTemplate jdbc;
    private final TherapyService therapies;
    private final TherapyResourceService resources;
    private final EntitlementService entitlements;
    private final PatientRecordService patients;
    private final ReferenceDataService referenceData;
    private final SettingsService settings;
    private final AuditService audit;
    private final Clock clock;

    SessionService(JdbcTemplate jdbc, TherapyService therapies, TherapyResourceService resources,
            EntitlementService entitlements, PatientRecordService patients, ReferenceDataService referenceData,
            SettingsService settings, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.therapies = therapies;
        this.resources = resources;
        this.entitlements = entitlements;
        this.patients = patients;
        this.referenceData = referenceData;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ScheduleDay day(LocalDate date) {
        return new ScheduleDay(date, slotTimes(), settings.integer(SettingKeys.WARD_THERAPY_BUFFER).orElse(null),
            sameSexRule(), resources.rooms(), resources.therapists().stream()
                .map(t -> new ScheduleDay.Therapist(t.id(), t.name(), t.genderCode(), t.active())).toList(),
            views(query("WHERE s.starts_at >= ? AND s.starts_at < ? ORDER BY s.starts_at, s.id", startOf(date),
                startOf(date.plusDays(1)))));
    }

    /** Books a session, or says which rule refuses it. */
    @Transactional
    public SessionView book(BookSessionRequest request, String userId) {
        // One booking at a time: two that overlap would otherwise wait for each other's constraint check.
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))", rs -> null, BOOKING_LOCK);
        long patient = patients.idOfPid(request.pid().strip())
            .filter(id -> patients.activeDefaultType(id).isPresent())
            .orElseThrow(() -> new InvalidInputException(List.of(FieldIssue.of("pid", "Unknown"))));
        TherapyView therapy = therapies.list().stream().filter(t -> t.active() && t.id() == request.therapyId())
            .findFirst()
            .orElseThrow(() -> new InvalidInputException(List.of(FieldIssue.of("therapyId", "Unknown"))));
        int buffer = settings.integer(SettingKeys.WARD_THERAPY_BUFFER)
            .orElseThrow(() -> new InvalidInputException(List.of(FieldIssue.of("time", "SlotTime"))));
        List<FieldIssue> issues = problems(request, patient, therapy);
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        long id;
        try {
            id = jdbc.queryForObject("INSERT INTO treatment.therapy_session (patient_id, therapy_id, plan_line_id, "
                    + "room_id, starts_at, duration_minutes, buffer_minutes, created_by) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id", Long.class, patient, therapy.id(),
                request.planLineId(), request.roomId(),
                Timestamp.from(request.date().atTime(request.time()).atZone(NumberSequenceService.HOSPITAL_ZONE)
                    .toInstant()), therapy.durationMinutes(), buffer, userId);
            for (Long therapist : request.therapistIds()) {
                jdbc.update("INSERT INTO treatment.session_therapist (session_id, therapist_id, busy) "
                    + "SELECT id, ?, busy FROM treatment.therapy_session WHERE id = ?", therapist, id);
            }
        } catch (DataIntegrityViolationException e) {
            throw clash(e);
        }
        record("THERAPY_SESSION_BOOKED", id, userId, Map.of());
        return find(id);
    }

    @Transactional
    public SessionView cancel(long id, String reasonCode, String userId) {
        return leave(id, SessionStatus.CANCELLED, CANCEL_REASONS, reasonCode, userId);
    }

    @Transactional
    public SessionView noShow(long id, String reasonCode, String userId) {
        return leave(id, SessionStatus.NO_SHOW, NO_SHOW_REASONS, reasonCode, userId);
    }

    /** The sessions of a day that the signed-in user gives, with allergies, so every patient shown is audited. */
    @Transactional
    public List<MySession> mine(LocalDate date, String userId, String ip) {
        List<Row> rows = given(date, userId);
        for (Long patient : rows.stream().map(Row::patientId).distinct().toList()) {
            audit.record(new AuditEvent(userId, null, ip, "PATIENT_RECORD_VIEWED", "patient",
                String.valueOf(patient), null, null, Map.of("view", "my-sessions")));
        }
        return mySessions(rows);
    }

    /** What the therapist's computer keeps for work without a connection. The pull audits it. */
    @Transactional(readOnly = true)
    public List<OfflineDay> offlineDays(String userId) {
        LocalDate today = LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
        return Stream.of(today, today.plusDays(1)).map(day -> new OfflineDay(day, mySessions(given(day, userId))))
            .toList();
    }

    /** @param sessions of the one therapist, in order */
    public record OfflineDay(LocalDate date, List<MySession> sessions) {
    }

    private List<Row> given(LocalDate date, String userId) {
        return query("WHERE s.starts_at >= ? AND s.starts_at < ? AND EXISTS (SELECT 1 "
            + "FROM treatment.session_therapist st JOIN treatment.therapist_profile p ON p.id = st.therapist_id "
            + "WHERE st.session_id = s.id AND p.user_id = ?) ORDER BY s.starts_at, s.id", startOf(date),
            startOf(date.plusDays(1)), Long.valueOf(userId));
    }

    private List<MySession> mySessions(List<Row> rows) {
        Map<Long, PatientBrief> briefs = patients.briefs(rows.stream().map(Row::patientId).distinct().toList());
        return rows.stream().map(row -> {
            SessionView s = row.view();
            PatientBrief patient = briefs.get(row.patientId());
            return new MySession(s.id(), patient.pid(), patient.name(), patient.sexCode(), patient.age(),
                patient.allergyStatus(), patient.allergies(), s.therapyNameEn(), s.therapyNameSi(),
                s.therapyNameTa(), row.room(), s.time(), s.endsAt(), s.status(), s.reasonCode(),
                sessionsLeft(row), row.usesHeat(), row.ruleMissed());
        }).toList();
    }

    private Integer sessionsLeft(Row row) {
        return entitlements.ofPatient(row.patientId()).stream()
            .filter(e -> row.entitlementId() != null && e.id() == row.entitlementId())
            .filter(e -> e.state() != EntitlementState.CANCELLED)
            .map(e -> e.sessionsTotal() - e.sessionsUsed()).findFirst().orElse(null);
    }

    private SessionView leave(long id, SessionStatus status, String reasons, String reasonCode, String userId) {
        if (!referenceData.isActive(reasons, reasonCode)) {
            throw new InvalidInputException(List.of(FieldIssue.of("reasonCode", "UnknownCode")));
        }
        int rows = jdbc.update("UPDATE treatment.therapy_session SET status = ?, reason_code = ?, "
            + "lock_version = lock_version + 1 WHERE id = ? AND status = 'SCHEDULED'", status.name(), reasonCode, id);
        SessionView session = find(id);
        if (rows == 0) {
            throw new SessionConflictException("The session is not scheduled any more");
        }
        record("THERAPY_SESSION_" + status, id, userId, Map.of("reason", reasonCode));
        return session;
    }

    /** Every rule that depends on a setting or the catalogue. */
    private List<FieldIssue> problems(BookSessionRequest request, long patient, TherapyView therapy) {
        List<FieldIssue> issues = new ArrayList<>();
        if (request.date().isBefore(LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE)))) {
            issues.add(FieldIssue.of("date", "NotInPast"));
        }
        if (!slotTimes().contains(request.time())) {
            issues.add(FieldIssue.of("time", "SlotTime"));
        }
        if (request.planLineId() != null && !followsCurrentPlan(request.planLineId(), patient, therapy.id())) {
            issues.add(FieldIssue.of("planLineId", "Unknown"));
        }
        Optional<TherapyRoomView> room = resources.rooms().stream()
            .filter(r -> r.active() && r.id() == request.roomId()).findFirst();
        if (room.isEmpty()) {
            issues.add(FieldIssue.of("roomId", "Unknown"));
        } else if (!room.get().roomType().equals(therapy.roomType())) {
            issues.add(FieldIssue.of("roomId", "RoomType"));
        }
        List<TherapistView> chosen = resources.therapists().stream()
            .filter(t -> t.active() && request.therapistIds().contains(t.id())).toList();
        String patientSex = patients.briefs(List.of(patient)).get(patient).sexCode();
        if (chosen.size() != request.therapistIds().size()) {
            issues.add(FieldIssue.of("therapistIds", "Unknown"));
        } else if (chosen.size() != therapy.staffCount()) {
            issues.add(FieldIssue.of("therapistIds", "StaffCount"));
        } else if (sameSexRule() && !chosen.stream().allMatch(t -> t.genderCode().equals(patientSex))) {
            issues.add(FieldIssue.of("therapistIds", "SameSex"));
        }
        return issues;
    }

    /** A line of the version in force; one of an earlier version is history. */
    private boolean followsCurrentPlan(long line, long patient, long therapy) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM treatment.treatment_plan_line l "
            + "JOIN treatment.treatment_plan p ON p.id = l.plan_id WHERE l.id = ? AND p.patient_id = ? "
            + "AND l.therapy_id = ? AND l.version = (SELECT max(v.version) FROM treatment.treatment_plan_version v "
            + "WHERE v.plan_id = l.plan_id))", Boolean.class, line, patient, therapy));
    }

    private static RuntimeException clash(DataIntegrityViolationException e) {
        String message = String.valueOf(e.getMostSpecificCause().getMessage());
        return CLASHES.entrySet().stream().filter(clash -> message.contains(clash.getKey())).findFirst()
            .<RuntimeException>map(clash -> new InvalidInputException(List.of(clash.getValue()))).orElse(e);
    }

    private List<LocalTime> slotTimes() {
        return settings.times(SettingKeys.WARD_THERAPY_SLOT_TIMES).orElse(List.of());
    }

    /** On unless the admin turned it off. */
    private boolean sameSexRule() {
        return settings.text(SettingKeys.WARD_THERAPY_SAME_SEX).filter(NO::equals).isEmpty();
    }

    private SessionView find(long id) {
        return views(query("WHERE s.id = ?", id)).stream().findFirst().orElseThrow(SessionNotFoundException::new);
    }

    private List<SessionView> views(List<Row> rows) {
        Map<Long, PatientName> names = patients.names(rows.stream().map(Row::patientId).distinct().toList());
        return rows.stream().map(row -> {
            SessionView s = row.view();
            PatientName patient = names.get(row.patientId());
            return new SessionView(s.id(), patient.pid(), patient.name(), s.therapyId(), s.therapyNameEn(),
                s.therapyNameSi(), s.therapyNameTa(), s.roomId(), s.therapistIds(), s.time(), s.endsAt(),
                s.freeFrom(), s.status(), s.reasonCode());
        }).toList();
    }

    private List<Row> query(String rest, Object... args) {
        return jdbc.query(SELECT + rest, SessionService::row, args);
    }

    private static Row row(ResultSet rs, int i) throws SQLException {
        LocalTime time = rs.getTimestamp("starts_at").toInstant().atZone(NumberSequenceService.HOSPITAL_ZONE)
            .toLocalTime();
        LocalTime ends = time.plusMinutes(rs.getInt("duration_minutes"));
        return new Row(rs.getLong("patient_id"), rs.getString("room"), rs.getObject("entitlement_id", Long.class),
            rs.getBoolean("uses_heat"), rs.getString("rule_missed"), new SessionView(rs.getLong("id"), null, null, rs.getLong("therapy_id"), rs.getString("name_en"),
                rs.getString("name_si"), rs.getString("name_ta"), rs.getLong("room_id"),
                List.of((Long[]) rs.getArray("therapists").getArray()), time, ends,
                ends.plusMinutes(rs.getInt("buffer_minutes")), SessionStatus.valueOf(rs.getString("status")),
                rs.getString("reason_code")));
    }

    private static Timestamp startOf(LocalDate date) {
        return Timestamp.from(date.atStartOfDay(NumberSequenceService.HOSPITAL_ZONE).toInstant());
    }

    private void record(String action, long id, String userId, Map<String, String> details) {
        audit.record(new AuditEvent(userId, null, null, action, "therapy_session", String.valueOf(id), null, null,
            details));
    }

    /** A session without the patient's name, which another module keeps. */
    private record Row(long patientId, String room, Long entitlementId, boolean usesHeat, String ruleMissed,
            SessionView view) {
    }
}
