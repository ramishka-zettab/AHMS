package com.zettab.ahms.opd;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.billing.Charge;
import com.zettab.ahms.billing.ChargeKind;
import com.zettab.ahms.billing.ChargeRequest;
import com.zettab.ahms.billing.ChargeService;
import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.money.Money;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates, changes and completes visits. Callers (check-in, walk-in, queue) check the permission before calling.
 * Audit rows carry ids and types, never the reason text.
 */
@Service
public class VisitService {

    private static final String ENTITY = "visit";
    private static final String SOURCE_MODULE = "opd";
    private static final int REASON_MAX = 500;
    private static final String COLUMNS = "id, visit_no, patient_id, doctor_id, appointment_id, visit_date, "
        + "visit_type, type_change_reason, status, source, consultation_amount";

    private final JdbcTemplate jdbc;
    private final PatientRecordService patients;
    private final NumberSequenceService numbers;
    private final ChargeService charges;
    private final SettingsService settings;
    private final AuditService audit;
    private final Clock clock;

    VisitService(JdbcTemplate jdbc, PatientRecordService patients, NumberSequenceService numbers,
            ChargeService charges, SettingsService settings, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.patients = patients;
        this.numbers = numbers;
        this.charges = charges;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * A visit for a patient who came without an appointment.
     *
     * @param type   paying or non-paying, or null for the patient's default
     * @param reason required when the type is not the patient's default
     */
    @Transactional
    public Visit walkIn(long patientId, long doctorId, PayerType type, String reason, String userId) {
        return create(patientId, doctorId, null, type, reason, today(), userId);
    }

    /** As {@link #walkIn}, for a visit entered offline on an earlier moment: it keeps the day it happened. */
    @Transactional
    public Visit walkInOn(LocalDate day, long patientId, long doctorId, PayerType type, String reason,
            String userId) {
        return create(patientId, doctorId, null, type, reason, day, userId);
    }

    /** Checks in today's booked appointment: the visit is created and the appointment is marked as arrived. */
    @Transactional
    public Visit checkIn(long appointmentId, PayerType type, String reason, String userId) {
        Appointment appointment = jdbc.query("SELECT patient_id, doctor_id, status, visit_type, type_change_reason, "
                + "(starts_at AT TIME ZONE ?)::date AS day FROM opd.appointment WHERE id = ? FOR UPDATE",
            (rs, i) -> new Appointment(rs.getLong("patient_id"), rs.getLong("doctor_id"), rs.getString("status"),
                rs.getDate("day").toLocalDate(), rs.getString("visit_type"), rs.getString("type_change_reason")),
            NumberSequenceService.HOSPITAL_ZONE.getId(), appointmentId)
            .stream().findFirst().orElseThrow(VisitNotFoundException::new);
        if (!appointment.status().equals("BOOKED")) {
            throw new VisitConflictException("Only a booked appointment can be checked in");
        }
        if (!appointment.day().equals(today())) {
            throw new VisitConflictException("Only today's appointment can be checked in");
        }
        // Without a type given now, the one chosen at booking applies.
        boolean booked = type == null && appointment.visitType() != null;
        Visit visit = create(appointment.patientId(), appointment.doctorId(), appointmentId,
            booked ? PayerType.valueOf(appointment.visitType()) : type, booked ? appointment.typeReason() : reason,
            today(), userId);
        jdbc.update("UPDATE opd.appointment SET status = 'ARRIVED', lock_version = lock_version + 1 WHERE id = ?",
            appointmentId);
        audit.record(new AuditEvent(userId, null, null, "APPOINTMENT_ARRIVED", "appointment",
            String.valueOf(appointmentId), null, null, Map.of("visitId", String.valueOf(visit.id()))));
        return visit;
    }

    /** Changes paying or non-paying on a visit that is not finished. */
    @Transactional
    public Visit changeType(long visitId, PayerType type, String reason, String userId) {
        if (type == null) {
            throw invalid("visitType", "Required");
        }
        Visit visit = lock(visitId);
        if (isFinished(visit)) {
            throw new VisitConflictException("The type of a finished visit cannot change");
        }
        if (visit.visitType() == type) {
            return visit;
        }
        requireReason(reason);
        jdbc.update("UPDATE opd.visit SET visit_type = ?, type_change_reason = ?, lock_version = lock_version + 1 "
            + "WHERE id = ?", type.name(), reason.strip(), visitId);
        auditTypeChange(visitId, visit.visitType(), type, userId);
        return find(visitId);
    }

    /**
     * Finishes the visit. A paying visit sends one consultation charge; completing again changes nothing.
     *
     * @throws InvalidInputException when a paying visit cannot be priced; the visit then stays open
     */
    @Transactional
    public Visit complete(long visitId, String userId) {
        Visit visit = lock(visitId);
        if (isFinished(visit)) {
            return visit;
        }
        Money amount = visit.visitType() == PayerType.PAYING ? charge(visit, userId) : Money.of(BigDecimal.ZERO);
        jdbc.update("UPDATE opd.visit SET status = 'COMPLETED', completed_at = ?, consultation_amount = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?",
            java.sql.Timestamp.from(clock.instant()), amount.amount(), visitId);
        if (visit.appointmentId() != null) {
            jdbc.update("UPDATE opd.appointment SET status = 'COMPLETED', lock_version = lock_version + 1 "
                + "WHERE id = ?", visit.appointmentId());
            audit.record(new AuditEvent(userId, null, null, "APPOINTMENT_COMPLETED", "appointment",
                String.valueOf(visit.appointmentId()), null, null, Map.of("visitId", String.valueOf(visitId))));
        }
        record(userId, "VISIT_COMPLETED", visitId, Map.of("visitType", visit.visitType().name()));
        return find(visitId);
    }

    @Transactional(readOnly = true)
    public Optional<Visit> get(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM opd.visit WHERE id = ?", VisitService::map, id).stream()
            .findFirst();
    }

    /** The patient's latest visits, newest first. */
    @Transactional(readOnly = true)
    public List<Visit> latestOf(long patientId, int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM opd.visit WHERE patient_id = ? "
            + "ORDER BY visit_date DESC, id DESC LIMIT ?", VisitService::map, patientId, limit);
    }

    /** The patient's visits on one hospital day, newest first. */
    @Transactional(readOnly = true)
    public List<Visit> on(long patientId, LocalDate day) {
        return jdbc.query("SELECT " + COLUMNS + " FROM opd.visit WHERE patient_id = ? AND visit_date = ? "
            + "ORDER BY id DESC", VisitService::map, patientId, day);
    }

    private Visit create(long patientId, long doctorId, Long appointmentId, PayerType type, String reason,
            LocalDate day, String userId) {
        PayerType usual = patients.activeDefaultType(patientId).map(PayerType::valueOf)
            .orElseThrow(() -> invalid("patientId", "Unknown"));
        Boolean onDuty = jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM opd.doctor_profile WHERE id = ? AND active)", Boolean.class, doctorId);
        if (!Boolean.TRUE.equals(onDuty)) {
            throw invalid("doctorId", "Unknown");
        }
        PayerType chosen = type == null ? usual : type;
        if (chosen != usual) {
            requireReason(reason);
        }
        List<Long> inserted = jdbc.queryForList("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, "
                + "appointment_id, visit_date, visit_type, type_change_reason, source, created_by) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING RETURNING id", Long.class,
            numbers.next("VISIT"), patientId, doctorId, appointmentId, day, chosen.name(),
            chosen == usual ? null : reason.strip(),
            (appointmentId == null ? VisitSource.WALK_IN : VisitSource.APPOINTMENT).name(), userId);
        if (inserted.isEmpty()) {
            throw new VisitConflictException("The patient already has an open visit today");
        }
        long id = inserted.get(0);
        record(userId, "VISIT_CREATED", id, Map.of("visitType", chosen.name()));
        if (chosen != usual) {
            auditTypeChange(id, usual, chosen, userId);
        }
        return find(id);
    }

    /** Sends the consultation charge: the follow-up price when the patient was seen within the window. */
    private Money charge(Visit visit, String userId) {
        boolean followUp = isFollowUp(visit);
        long priceItem = settings.integer(followUp ? SettingKeys.MONEY_CONSULTATION_FOLLOW_UP_PRICE_ITEM
                : SettingKeys.MONEY_CONSULTATION_PRICE_ITEM)
            .orElseThrow(() -> invalid("consultationPriceItem", "NotSet"));
        return charges.emit(new ChargeRequest(visit.patientId(), visit.id(), null, visit.visitType(), SOURCE_MODULE,
                String.valueOf(visit.id()), SOURCE_MODULE + "-visit-" + visit.id() + "-consultation",
                ChargeKind.CONSULTATION, followUp ? "Follow-up consultation" : "Consultation", BigDecimal.ONE,
                priceItem, visit.visitDate(), false, userId))
            .map(Charge::amount)
            .orElseThrow(() -> new IllegalStateException("a paying visit got no charge"));
    }

    private boolean isFollowUp(Visit visit) {
        LocalDate last = jdbc.queryForObject("SELECT max(visit_date) FROM opd.visit WHERE patient_id = ? AND id <> ? "
            + "AND visit_date <= ? AND status IN ('COMPLETED', 'BILLED')", LocalDate.class, visit.patientId(),
            visit.id(), visit.visitDate());
        if (last == null) {
            return false;
        }
        int window = settings.integer(SettingKeys.LIMITS_FOLLOW_UP_WINDOW)
            .orElseThrow(() -> invalid("followUpWindow", "NotSet"));
        return ChronoUnit.DAYS.between(last, visit.visitDate()) <= window;
    }

    private Visit lock(long id) {
        return query("SELECT " + COLUMNS + " FROM opd.visit WHERE id = ? FOR UPDATE", id);
    }

    private Visit find(long id) {
        return query("SELECT " + COLUMNS + " FROM opd.visit WHERE id = ?", id);
    }

    private Visit query(String sql, long id) {
        return jdbc.query(sql, VisitService::map, id).stream().findFirst().orElseThrow(VisitNotFoundException::new);
    }

    private void auditTypeChange(long visitId, PayerType from, PayerType to, String userId) {
        record(userId, "VISIT_TYPE_CHANGED", visitId, Map.of("from", from.name(), "to", to.name()));
    }

    private void record(String userId, String action, long visitId, Map<String, String> details) {
        audit.record(new AuditEvent(userId, null, null, action, ENTITY, String.valueOf(visitId), null, null,
            details));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
    }

    private static boolean isFinished(Visit visit) {
        return visit.status() == VisitStatus.COMPLETED || visit.status() == VisitStatus.BILLED;
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.strip().length() > REASON_MAX) {
            throw invalid("reason", "Required");
        }
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    private static Visit map(ResultSet rs, int row) throws SQLException {
        long appointment = rs.getLong("appointment_id");
        Long appointmentId = rs.wasNull() ? null : appointment;
        BigDecimal amount = rs.getBigDecimal("consultation_amount");
        return new Visit(rs.getLong("id"), rs.getString("visit_no"), rs.getLong("patient_id"),
            rs.getLong("doctor_id"), appointmentId, rs.getDate("visit_date").toLocalDate(),
            PayerType.valueOf(rs.getString("visit_type")), rs.getString("type_change_reason"),
            VisitStatus.valueOf(rs.getString("status")), VisitSource.valueOf(rs.getString("source")),
            amount == null ? null : Money.of(amount));
    }

    private record Appointment(long patientId, long doctorId, String status, LocalDate day, String visitType,
            String typeReason) {
    }
}
