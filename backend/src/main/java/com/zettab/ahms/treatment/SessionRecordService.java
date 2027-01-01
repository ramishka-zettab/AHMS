package com.zettab.ahms.treatment;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.billing.ChargeKind;
import com.zettab.ahms.billing.ChargeRequest;
import com.zettab.ahms.billing.ChargeService;
import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.ipd.AdmissionService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.opd.Visit;
import com.zettab.ahms.opd.VisitService;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.refdata.RefItem;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.sync.ChangeContext;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Starting and ending a therapy session (AHMS-69), by a therapist of that session only. A completed or partial session
 * is paid by the package of the patient's plan, or else sends one charge, in the same transaction. The same start or
 * end again changes nothing, so a repeat after a lost answer is safe.
 */
@Service
public class SessionRecordService {

    private static final String SOURCE_MODULE = "treatment";
    private static final String CHARGE_KEY_PREFIX = "treatment-session-";
    private static final String PRE_CHECKS = "session_pre_check";
    private static final String REASONS = "session_skip_reason";

    private final JdbcTemplate jdbc;
    private final EntitlementService entitlements;
    private final ChargeService charges;
    private final AdmissionService admissions;
    private final VisitService visits;
    private final PatientRecordService patients;
    private final ReferenceDataService referenceData;
    private final SettingsService settings;
    private final AuditService audit;
    private final Clock clock;

    SessionRecordService(JdbcTemplate jdbc, EntitlementService entitlements, ChargeService charges,
            AdmissionService admissions, VisitService visits, PatientRecordService patients,
            ReferenceDataService referenceData, SettingsService settings, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.entitlements = entitlements;
        this.charges = charges;
        this.admissions = admissions;
        this.visits = visits;
        this.patients = patients;
        this.referenceData = referenceData;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public void start(long id, StartSessionRequest request, String userId, String ip) {
        start(id, request, new Entry(userId, null, ip, clock.instant()));
    }

    /** A start made without a connection. A rule it misses by now is recorded, because the session was given. */
    @Transactional
    public void startOffline(long id, StartSessionRequest request, ChangeContext context) {
        start(id, request, Entry.of(context));
    }

    @Transactional
    public void end(long id, EndSessionRequest request, String userId, String ip) {
        end(id, request, new Entry(userId, null, ip, clock.instant()));
    }

    @Transactional
    public void endOffline(long id, EndSessionRequest request, ChangeContext context) {
        end(id, request, Entry.of(context));
    }

    private void start(long id, StartSessionRequest request, Entry entry) {
        Session session = lock(id, entry.userId());
        if (session.status() == SessionStatus.IN_PROGRESS && entry.userId().equals(session.startedBy())
                && request.systolic().equals(session.systolic()) && request.diastolic().equals(session.diastolic())) {
            return;
        }
        requireScheduledToday(session, entry);
        if (request.diastolic() >= request.systolic()) {
            throw invalid("diastolic", "BpOrder");
        }
        for (String code : request.preChecks()) {
            requireKnown(PRE_CHECKS, code, "preChecks", entry);
        }
        Optional<SessionRule> missed = missedRule(session, request);
        if (missed.isPresent() && !entry.offline()) {
            throw invalid(missed.get().field(), missed.get().code());
        }
        jdbc.update("INSERT INTO treatment.session_record (session_id, bp_systolic, bp_diastolic, started_at, "
                + "started_by, rule_missed, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", id, request.systolic(),
            request.diastolic(), Timestamp.from(entry.at()), entry.userId(), missed.map(SessionRule::name).orElse(null),
            Timestamp.from(clock.instant()));
        for (String code : request.preChecks()) {
            jdbc.update("INSERT INTO treatment.session_pre_check (session_id, check_code) VALUES (?, ?)", id, code);
        }
        move(id, SessionStatus.IN_PROGRESS, null);
        record("THERAPY_SESSION_STARTED", id, entry,
            missed.map(rule -> Map.of("ruleMissed", rule.name())).orElse(Map.of()));
    }

    private void end(long id, EndSessionRequest request, Entry entry) {
        SessionStatus outcome = SessionStatus.valueOf(request.outcome().name());
        String reason = outcome == SessionStatus.DONE ? null : request.reasonCode();
        Session session = lock(id, entry.userId());
        if (session.status() == outcome && entry.userId().equals(session.endedBy())
                && Objects.equals(reason, session.reasonCode())) {
            return;
        }
        // A skip from a screen that showed it as not started would end the session another therapist is giving.
        if (session.status() == SessionStatus.IN_PROGRESS && outcome == SessionStatus.SKIPPED
                && request.from() != SessionStatus.IN_PROGRESS && !entry.userId().equals(session.startedBy())) {
            throw new SessionConflictException("The session has already started");
        }
        if (session.status() != SessionStatus.IN_PROGRESS) {
            requireScheduledToday(session, entry);
            if (outcome != SessionStatus.SKIPPED) {
                throw new SessionConflictException("The session has not started");
            }
        }
        if (outcome != SessionStatus.DONE) {
            requireKnown(REASONS, reason, "reasonCode", entry);
        }
        Timestamp at = Timestamp.from(entry.at());
        jdbc.update("INSERT INTO treatment.session_record (session_id, ended_at, ended_by, closed_at) "
                + "VALUES (?, ?, ?, ?) ON CONFLICT (session_id) DO UPDATE SET ended_at = EXCLUDED.ended_at, "
                + "ended_by = EXCLUDED.ended_by, closed_at = EXCLUDED.closed_at", id, at, entry.userId(),
            Timestamp.from(clock.instant()));
        move(id, outcome, reason);
        Map<String, String> details = new HashMap<>();
        if (reason != null) {
            details.put("reason", reason);
        }
        if (outcome != SessionStatus.SKIPPED) {
            details.put("paidBy", pay(session, entry.userId()));
        }
        record("THERAPY_SESSION_" + outcome, id, entry, details);
    }

    /** From the package of the plan while it covers the session, else one charge. */
    private String pay(Session session, String userId) {
        if (session.entitlementId() != null && entitlements.covers(session.entitlementId(), session.id())) {
            entitlements.useSession(session.entitlementId(), session.id(), userId);
            return "PACKAGE";
        }
        Optional<AdmissionService.Stay> stay = admissions.at(session.patientId(), session.startsAt());
        Optional<Visit> visit = stay.isPresent() ? Optional.empty()
            : visits.on(session.patientId(), session.day()).stream().findFirst();
        PayerType payer = stay.map(AdmissionService.Stay::wardType).or(() -> visit.map(Visit::visitType))
            .orElseGet(() -> PayerType.valueOf(
                patients.defaultTypes(List.of(session.patientId())).get(session.patientId())));
        return charges.emit(new ChargeRequest(session.patientId(), visit.map(Visit::id).orElse(null),
            stay.map(AdmissionService.Stay::id).orElse(null), payer, SOURCE_MODULE, String.valueOf(session.id()),
            CHARGE_KEY_PREFIX + session.id(), ChargeKind.THERAPY, session.therapyName(), BigDecimal.ONE,
            session.priceItemId(), session.day(), entitlements.holdsPackage(session.patientId(), session.day()),
            userId)).isPresent() ? "CHARGE" : "FREE";
    }

    private Optional<SessionRule> missedRule(Session session, StartSessionRequest request) {
        boolean complete = referenceData.find(PRE_CHECKS).stream().flatMap(list -> list.items().stream())
            .filter(RefItem::active).allMatch(item -> request.preChecks().contains(item.code()));
        if (!complete) {
            return Optional.of(SessionRule.PRE_CHECK_MISSING);
        }
        if (!session.usesHeat()) {
            return Optional.empty();
        }
        Optional<Integer> systolicMin = settings.integer(SettingKeys.WARD_HEAT_BP_SYSTOLIC_MIN);
        Optional<Integer> systolicMax = settings.integer(SettingKeys.WARD_HEAT_BP_SYSTOLIC_MAX);
        Optional<Integer> diastolicMin = settings.integer(SettingKeys.WARD_HEAT_BP_DIASTOLIC_MIN);
        Optional<Integer> diastolicMax = settings.integer(SettingKeys.WARD_HEAT_BP_DIASTOLIC_MAX);
        if (systolicMin.isEmpty() || systolicMax.isEmpty() || diastolicMin.isEmpty() || diastolicMax.isEmpty()) {
            return Optional.of(SessionRule.BP_WINDOW_NOT_SET);
        }
        boolean inside = request.systolic() >= systolicMin.get() && request.systolic() <= systolicMax.get()
            && request.diastolic() >= diastolicMin.get() && request.diastolic() <= diastolicMax.get();
        return inside ? Optional.empty() : Optional.of(SessionRule.BP_OUTSIDE_WINDOW);
    }

    private static void requireScheduledToday(Session session, Entry entry) {
        if (session.status() != SessionStatus.SCHEDULED) {
            throw new SessionConflictException("The session is not scheduled any more");
        }
        if (!session.day().equals(LocalDate.ofInstant(entry.at(), NumberSequenceService.HOSPITAL_ZONE))) {
            throw invalid("session", "NotToday");
        }
    }

    /** A code in use; one that was retired since is accepted from an offline computer. */
    private void requireKnown(String list, String code, String field, Entry entry) {
        boolean known = code != null && (entry.offline()
            ? referenceData.find(list).stream().flatMap(l -> l.items().stream()).anyMatch(i -> i.code().equals(code))
            : referenceData.isActive(list, code));
        if (!known) {
            throw invalid(field, "UnknownCode");
        }
    }

    private void move(long id, SessionStatus status, String reason) {
        jdbc.update("UPDATE treatment.therapy_session SET status = ?, reason_code = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?", status.name(), reason, id);
    }

    /** Another therapist's session is answered as one that does not exist. */
    private Session lock(long id, String userId) {
        // Locked first and read after, so the record of whoever held the lock is seen.
        List<Long> own = jdbc.queryForList("SELECT s.id FROM treatment.therapy_session s WHERE s.id = ? AND EXISTS ("
            + "SELECT 1 FROM treatment.session_therapist st JOIN treatment.therapist_profile p "
            + "ON p.id = st.therapist_id WHERE st.session_id = s.id AND p.user_id = ?) FOR UPDATE OF s", Long.class,
            id, Long.valueOf(userId));
        if (own.isEmpty()) {
            throw new SessionNotFoundException();
        }
        return jdbc.queryForObject("SELECT s.id, s.patient_id, s.status, s.reason_code, s.starts_at, t.name_en, "
                + "t.price_item_id, t.uses_heat, r.bp_systolic, r.bp_diastolic, r.started_by, r.ended_by, "
                + "(SELECT v.entitlement_id FROM treatment.treatment_plan_line l "
                + "JOIN treatment.treatment_plan_version v ON v.plan_id = l.plan_id WHERE l.id = s.plan_line_id "
                + "ORDER BY v.version DESC LIMIT 1) AS entitlement_id FROM treatment.therapy_session s "
                + "JOIN treatment.therapy t ON t.id = s.therapy_id "
                + "LEFT JOIN treatment.session_record r ON r.session_id = s.id WHERE s.id = ?",
            (rs, row) -> new Session(rs.getLong("id"), rs.getLong("patient_id"),
                SessionStatus.valueOf(rs.getString("status")), rs.getString("reason_code"),
                rs.getTimestamp("starts_at").toInstant(), rs.getString("name_en"), rs.getLong("price_item_id"),
                rs.getBoolean("uses_heat"), rs.getObject("bp_systolic", Integer.class),
                rs.getObject("bp_diastolic", Integer.class), rs.getString("started_by"), rs.getString("ended_by"),
                rs.getObject("entitlement_id", Long.class)), id);
    }

    private void record(String action, long id, Entry entry, Map<String, String> details) {
        audit.record(new AuditEvent(entry.userId(), entry.deviceId(), entry.ip(), action, "therapy_session",
            String.valueOf(id), null, null, details));
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    /** Who recorded it, where and when it happened. Only an uploaded entry names a device. */
    private record Entry(String userId, String deviceId, String ip, Instant at) {

        static Entry of(ChangeContext context) {
            return new Entry(context.principal().userId(), context.deviceId(), context.ipAddress(), context.eventAt());
        }

        boolean offline() {
            return deviceId != null;
        }
    }

    private record Session(long id, long patientId, SessionStatus status, String reasonCode, Instant startsAt,
            String therapyName, long priceItemId, boolean usesHeat, Integer systolic, Integer diastolic,
            String startedBy, String endedBy, Long entitlementId) {

        LocalDate day() {
            return LocalDate.ofInstant(startsAt, NumberSequenceService.HOSPITAL_ZONE);
        }
    }
}
