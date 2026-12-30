package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.billing.PriceLookup;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.settings.TestSettings;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.money.Money;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** AHMS-84: creating, changing and completing visits, and the one consultation charge. */
@Import(VisitServiceIT.Prices.class)
class VisitServiceIT extends PostgresIntegrationTest {

    private static final int FIRST_ITEM = 901;
    private static final int FOLLOW_UP_ITEM = 902;
    private static final int UNPRICED_ITEM = 903;

    /** Stands in for the price list (AHMS-86). */
    @TestConfiguration(proxyBeanMethods = false)
    static class Prices {
        @Bean
        @Primary   // over the price list: these tests choose their own prices
        PriceLookup priceLookup() {
            return (item, on) -> item == FIRST_ITEM ? Optional.of(Money.of("500.00"))
                : item == FOLLOW_UP_ITEM ? Optional.of(Money.of("300.00")) : Optional.empty();
        }
    }

    @Autowired
    VisitService visits;

    @Autowired
    SettingsService settings;

    @Autowired
    JdbcTemplate jdbc;

    private String actor;
    private long doctor;

    @BeforeEach
    void setUp() {
        actor = String.valueOf(OpdFixtures.user(jdbc));
        doctor = OpdFixtures.doctor(jdbc, true);
        set(SettingKeys.MONEY_CONSULTATION_PRICE_ITEM, String.valueOf(FIRST_ITEM));
        set(SettingKeys.MONEY_CONSULTATION_FOLLOW_UP_PRICE_ITEM, String.valueOf(FOLLOW_UP_ITEM));
        set(SettingKeys.LIMITS_FOLLOW_UP_WINDOW, "30");
    }

    /** The seeded values are unset; the test database is shared, so they are put back. */
    @AfterEach
    void unsetSettings() {
        set(SettingKeys.MONEY_CONSULTATION_PRICE_ITEM, null);
        set(SettingKeys.MONEY_CONSULTATION_FOLLOW_UP_PRICE_ITEM, null);
        set(SettingKeys.LIMITS_FOLLOW_UP_WINDOW, null);
    }

    private void set(String key, String value) {
        TestSettings.set(jdbc, settings, key, value);
    }

    private long patient(String type) {
        return OpdFixtures.patient(jdbc, type, "ACTIVE");
    }

    private static LocalDate today() {
        return LocalDate.now(NumberSequenceService.HOSPITAL_ZONE);
    }

    private long appointment(long patientId, int daysFromToday, String status) {
        return jdbc.queryForObject("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, status, "
            + "created_by) VALUES (?, ?, (?::date + time '12:00') AT TIME ZONE 'Asia/Colombo', ?, 'it') RETURNING id",
            Long.class, patientId, doctor, today().plusDays(daysFromToday), status);
    }

    private void earlierCompletedVisit(long patientId, int daysAgo) {
        jdbc.update("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, visit_type, status, source, "
            + "created_by, completed_at, consultation_amount) VALUES (?, ?, ?, ?, 'PAYING', 'COMPLETED', 'WALK_IN', "
            + "'it', now(), 0)", "IT-" + UUID.randomUUID().toString().substring(0, 12), patientId, doctor,
            today().minusDays(daysAgo));
    }

    private List<Map<String, Object>> charges(long visitId) {
        return jdbc.queryForList("SELECT kind, payer_type, amount, price_item_id, source_module, source_id "
            // By source, not visit_id: other tests commit charges with made-up visit ids.
            + "FROM billing.charge WHERE source_module = 'opd' AND source_id = ?", String.valueOf(visitId));
    }

    private List<String> auditActions(long visitId) {
        return jdbc.queryForList("SELECT action FROM audit.audit_event WHERE entity = 'visit' AND entity_id = ? "
            + "ORDER BY id", String.class, String.valueOf(visitId));
    }

    @Test
    void aWalkInTakesTheTypeFromThePatientAndGetsANumber() {
        Visit visit = visits.walkIn(patient("NON_PAYING"), doctor, null, null, actor);

        assertThat(visit.visitType()).isEqualTo(PayerType.NON_PAYING);
        assertThat(visit.status()).isEqualTo(VisitStatus.OPEN);
        assertThat(visit.source()).isEqualTo(VisitSource.WALK_IN);
        assertThat(visit.visitDate()).isEqualTo(today());
        assertThat(visit.visitNo()).matches("V-" + today().getYear() + "-\\d{6}");
        assertThat(auditActions(visit.id())).containsExactly("VISIT_CREATED");
    }

    @Test
    void aTypeOtherThanThePatientsNeedsAReasonAndIsAudited() {
        long patient = patient("PAYING");

        assertThatThrownBy(() -> visits.walkIn(patient, doctor, PayerType.NON_PAYING, "  ", actor))
            .isInstanceOf(InvalidInputException.class);
        Visit visit = visits.walkIn(patient, doctor, PayerType.NON_PAYING, "Cannot pay today", actor);

        assertThat(visit.typeChangeReason()).isEqualTo("Cannot pay today");
        assertThat(auditActions(visit.id())).containsExactly("VISIT_CREATED", "VISIT_TYPE_CHANGED");
    }

    @Test
    void changingTheTypeLaterNeedsAReasonAndTheAuditRowHoldsNoText() {
        Visit visit = visits.walkIn(patient("PAYING"), doctor, null, null, actor);

        assertThatThrownBy(() -> visits.changeType(visit.id(), PayerType.NON_PAYING, null, actor))
            .isInstanceOf(InvalidInputException.class);
        Visit changed = visits.changeType(visit.id(), PayerType.NON_PAYING, "Secret hardship", actor);

        assertThat(changed.visitType()).isEqualTo(PayerType.NON_PAYING);
        assertThat(auditActions(visit.id())).containsExactly("VISIT_CREATED", "VISIT_TYPE_CHANGED");
        assertThat(jdbc.queryForList("SELECT details::text FROM audit.audit_event WHERE entity = 'visit' "
            + "AND entity_id = ?", String.class, String.valueOf(visit.id())))
            .noneMatch(details -> details != null && details.contains("hardship"));
    }

    @Test
    void aPatientCannotHaveTwoOpenVisitsOnOneDay() {
        long patient = patient("PAYING");
        visits.walkIn(patient, doctor, null, null, actor);

        assertThatThrownBy(() -> visits.walkIn(patient, doctor, null, null, actor))
            .isInstanceOf(VisitConflictException.class);
    }

    @Test
    void parallelWalkInsForOnePatientCreateOneVisit() throws Exception {
        long patient = patient("PAYING");
        int callers = 6;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> {
                    try {
                        visits.walkIn(patient, doctor, null, null, actor);
                        return true;
                    } catch (VisitConflictException e) {
                        return false;
                    }
                }));
            }
            int created = 0;
            for (Future<Boolean> result : results) {
                created += result.get() ? 1 : 0;
            }
            assertThat(created).isEqualTo(1);
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void anUnknownOrInactivePatientOrDoctorIsRefused() {
        long inactivePatient = OpdFixtures.patient(jdbc, "PAYING", "INACTIVE");
        long inactiveDoctor = OpdFixtures.doctor(jdbc, false);

        assertThatThrownBy(() -> visits.walkIn(-1, doctor, null, null, actor))
            .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> visits.walkIn(inactivePatient, doctor, null, null, actor))
            .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> visits.walkIn(patient("PAYING"), inactiveDoctor, null, null, actor))
            .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void checkingInAnAppointmentCreatesTheVisitAndCompletingClosesBoth() {
        long patient = patient("PAYING");
        long appointment = appointment(patient, 0, "BOOKED");

        Visit visit = visits.checkIn(appointment, null, null, actor);
        assertThat(visit.source()).isEqualTo(VisitSource.APPOINTMENT);
        assertThat(visit.appointmentId()).isEqualTo(appointment);
        assertThat(visit.doctorId()).isEqualTo(doctor);
        assertThat(appointmentStatus(appointment)).isEqualTo("ARRIVED");

        visits.complete(visit.id(), actor);
        assertThat(appointmentStatus(appointment)).isEqualTo("COMPLETED");
    }

    private String appointmentStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM opd.appointment WHERE id = ?", String.class, id);
    }

    @Test
    void onlyTodaysBookedAppointmentCanBeCheckedIn() {
        long tomorrow = appointment(patient("PAYING"), 1, "BOOKED");
        long noShow = appointment(patient("PAYING"), 0, "NO_SHOW");

        assertThatThrownBy(() -> visits.checkIn(tomorrow, null, null, actor))
            .isInstanceOf(VisitConflictException.class);
        assertThatThrownBy(() -> visits.checkIn(noShow, null, null, actor))
            .isInstanceOf(VisitConflictException.class);
        assertThatThrownBy(() -> visits.checkIn(-1, null, null, actor)).isInstanceOf(VisitNotFoundException.class);
    }

    @Test
    void completingAPayingVisitTwiceMakesOneCharge() {
        Visit visit = visits.walkIn(patient("PAYING"), doctor, null, null, actor);

        Visit first = visits.complete(visit.id(), actor);
        Visit second = visits.complete(visit.id(), actor);

        assertThat(first.status()).isEqualTo(VisitStatus.COMPLETED);
        assertThat(first.consultationAmount()).isEqualTo(Money.of("500.00"));
        assertThat(second).isEqualTo(first);
        assertThat(charges(visit.id())).singleElement().satisfies(charge -> {
            assertThat(charge).containsEntry("kind", "CONSULTATION").containsEntry("payer_type", "PAYING")
                .containsEntry("source_module", "opd").containsEntry("source_id", String.valueOf(visit.id()))
                .containsEntry("amount", new BigDecimal("500.00"));
        });
        assertThat(auditActions(visit.id())).containsExactly("VISIT_CREATED", "VISIT_COMPLETED");
    }

    @Test
    void aVisitWithinTheWindowIsAFollowUpAndOneOutsideItIsNot() {
        long recent = patient("PAYING");
        earlierCompletedVisit(recent, 30);
        long old = patient("PAYING");
        earlierCompletedVisit(old, 31);

        long otherDoctor = OpdFixtures.doctor(jdbc, true);   // a follow-up counts with any doctor
        assertThat(visits.complete(visits.walkIn(recent, otherDoctor, null, null, actor).id(), actor)
            .consultationAmount()).isEqualTo(Money.of("300.00"));
        assertThat(visits.complete(visits.walkIn(old, doctor, null, null, actor).id(), actor).consultationAmount())
            .isEqualTo(Money.of("500.00"));
    }

    @Test
    void aNonPayingVisitRecordsZeroAndSendsNoChargeEvenWithNothingConfigured() {
        unsetSettings();
        Visit visit = visits.walkIn(patient("NON_PAYING"), doctor, null, null, actor);

        Visit completed = visits.complete(visit.id(), actor);

        assertThat(completed.consultationAmount()).isEqualTo(Money.of("0.00"));
        assertThat(charges(visit.id())).isEmpty();
    }

    /** Refused completions must leave the visit open and unbilled. */
    private void assertCompletionRefused(Visit visit) {
        assertThatThrownBy(() -> visits.complete(visit.id(), actor)).isInstanceOf(InvalidInputException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM opd.visit WHERE id = ?", String.class, visit.id()))
            .isEqualTo("OPEN");
        assertThat(charges(visit.id())).isEmpty();
    }

    @Test
    void aPayingVisitIsNotCompletedWithoutAPriceItemOrAPrice() {
        Visit visit = visits.walkIn(patient("PAYING"), doctor, null, null, actor);

        set(SettingKeys.MONEY_CONSULTATION_PRICE_ITEM, null);
        assertCompletionRefused(visit);
        set(SettingKeys.MONEY_CONSULTATION_PRICE_ITEM, String.valueOf(UNPRICED_ITEM));
        assertCompletionRefused(visit);
    }

    @Test
    void theWindowIsOnlyNeededForAPatientSeenBefore() {
        set(SettingKeys.LIMITS_FOLLOW_UP_WINDOW, null);
        long returning = patient("PAYING");
        earlierCompletedVisit(returning, 5);

        assertCompletionRefused(visits.walkIn(returning, doctor, null, null, actor));
        Visit fresh = visits.walkIn(patient("PAYING"), doctor, null, null, actor);
        assertThat(visits.complete(fresh.id(), actor).consultationAmount()).isEqualTo(Money.of("500.00"));
    }

    @Test
    void theTypeOfACompletedVisitCannotChange() {
        Visit visit = visits.walkIn(patient("PAYING"), doctor, null, null, actor);
        visits.complete(visit.id(), actor);

        assertThatThrownBy(() -> visits.changeType(visit.id(), PayerType.NON_PAYING, "late", actor))
            .isInstanceOf(VisitConflictException.class);
        assertThatThrownBy(() -> visits.complete(-1, actor)).isInstanceOf(VisitNotFoundException.class);
    }

    /** AHMS-116: what a prescription needs to find its visit. */
    @Test
    void aVisitIsFoundByItsIdAndByPatientNewestFirst() {
        long patient = patient("PAYING");
        earlierCompletedVisit(patient, 3);
        earlierCompletedVisit(patient, 1);
        Visit now = visits.walkIn(patient, doctor, null, null, actor);

        assertThat(visits.get(now.id())).contains(now);
        assertThat(visits.get(-1)).isEmpty();
        assertThat(visits.latestOf(patient, 2)).extracting(Visit::visitDate)
            .containsExactly(today(), today().minusDays(1));
        assertThat(visits.on(patient, today().minusDays(3))).extracting(Visit::visitDate)
            .containsExactly(today().minusDays(3));
        assertThat(visits.on(patient, today().minusDays(2))).isEmpty();
    }
}
