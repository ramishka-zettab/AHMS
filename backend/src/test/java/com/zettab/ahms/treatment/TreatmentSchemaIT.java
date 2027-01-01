package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Constraints and triggers of the treatment tables (AHMS-48), with synthetic data only. */
class TreatmentSchemaIT extends PostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private void rolledBack(Runnable body) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    private void refused(String expected, Runnable body) {
        assertThatThrownBy(() -> rolledBack(body)).hasMessageContaining(expected);
    }

    private static String unique() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private long id(String sql, Object... args) {
        return jdbc.queryForObject(sql + " RETURNING id", Long.class, args);
    }

    private long patient() {
        return id("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, preferred_language, "
            + "patient_type_default) VALUES (?, 'Test', 'M', DATE '1980-01-01', 'EN', 'PAYING')", unique());
    }

    private long priceItem(String category) {
        return id("INSERT INTO billing.price_item (category, name_en, created_by) VALUES (?, ?, 'test')", category,
            unique());
    }

    private long therapy(String name, int minutes, int staff) {
        return id("INSERT INTO treatment.therapy (name_en, duration_minutes, room_type_code, staff_count, "
            + "price_item_id) VALUES (?, ?, 'TEST', ?, ?)", name, minutes, staff, priceItem("THERAPY"));
    }

    private long therapy() {
        return therapy(unique(), 60, 1);
    }

    private long packageDef(int days, int sessions) {
        return id("INSERT INTO treatment.package_def (name_en, days, sessions, price_item_id) VALUES (?, ?, ?, ?)",
            unique(), days, sessions, priceItem("PACKAGE"));
    }

    private long entitlement(long patient, int sessions, String from, String to) {
        return id("INSERT INTO treatment.package_entitlement (entitlement_no, patient_id, package_id, visit_id, "
            + "sessions_total, valid_from, valid_to, request_key, created_by) "
            + "VALUES (?, ?, ?, ?, ?, ?::date, ?::date, ?, 'test')", unique(), patient, packageDef(7, 7),
            visit(patient), sessions, from, to, unique());
    }

    private long entitlement(long patient, int sessions) {
        return entitlement(patient, sessions, today(0), today(30));
    }

    /** The hospital's date, some days from now. */
    private String today(int plusDays) {
        return jdbc.queryForObject("SELECT ((now() AT TIME ZONE 'Asia/Colombo')::date + ?)::text", String.class,
            plusDays);
    }

    private long visit(long patient) {
        long doctor = id("INSERT INTO opd.doctor_profile (user_id, registration_number) VALUES (?, ?)",
            id("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Test doctor')",
                unique().toLowerCase()), unique());
        return id("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, visit_type, source, status, "
            + "completed_at, consultation_amount, created_by) VALUES (?, ?, ?, current_date, 'PAYING', 'WALK_IN', "
            + "'COMPLETED', now(), 0, 'test')", unique(), patient, doctor);
    }

    private static final String CANCEL = "UPDATE treatment.package_entitlement SET cancelled_at = now(), "
        + "cancelled_by = 'test', cancel_reason = 'Test' WHERE id = ?";

    private long plan(long patient) {
        return id("INSERT INTO treatment.treatment_plan (patient_id, request_key, created_by) "
            + "VALUES (?, ?, 'test')", patient, unique());
    }

    private long planVersion(long plan, int version, Long entitlement) {
        jdbc.update("INSERT INTO treatment.treatment_plan_version (plan_id, version, start_date, entitlement_id, "
            + "created_by) VALUES (?, ?, DATE '2027-01-01', ?, 'test')", plan, version, entitlement);
        return plan;
    }

    private long line(int from, int to, String frequency) {
        return id("INSERT INTO treatment.treatment_plan_line (plan_id, version, therapy_id, from_day, to_day, "
            + "frequency, start_time) VALUES (?, 1, ?, ?, ?, ?, TIME '09:00')", planVersion(plan(patient()), 1, null),
            therapy(), from, to, frequency);
    }

    private long room() {
        return id("INSERT INTO treatment.therapy_room (name, room_type_code) VALUES (?, 'TEST')", unique());
    }

    /** One hour from a full hour of the hospital's day, some days from now, with 15 minutes of buffer. */
    private long session(long patient, long room, int plusDays, String time, String status, String reason) {
        return id("INSERT INTO treatment.therapy_session (patient_id, therapy_id, room_id, starts_at, "
            + "duration_minutes, buffer_minutes, status, reason_code, created_by) VALUES (?, ?, ?, "
            + "(?::date + ?::time) AT TIME ZONE 'Asia/Colombo', 60, 15, ?, ?, 'test')", patient, therapy(), room,
            today(plusDays), time, status, reason);
    }

    private long session(long patient, String status, String reason) {
        return session(patient, room(), 0, "08:00", status, reason);
    }

    private long booked(long patient, long room, String time) {
        return session(patient, room, 0, time, "SCHEDULED", null);
    }

    private long assign(long session, long therapist) {
        jdbc.update("INSERT INTO treatment.session_therapist (session_id, therapist_id, busy) "
            + "SELECT id, ?, busy FROM treatment.therapy_session WHERE id = ?", therapist, session);
        return session;
    }

    private void to(String status, long session) {
        jdbc.update("UPDATE treatment.therapy_session SET status = ?, reason_code = ? WHERE id = ?", status,
            List.of("IN_PROGRESS", "DONE", "SCHEDULED").contains(status) ? null : "TEST", session);
    }

    private long use(long entitlement, long session) {
        return id("INSERT INTO treatment.entitlement_usage (entitlement_id, session_id, created_by) "
            + "VALUES (?, ?, 'test')", entitlement, session);
    }

    private long therapist(String gender) {
        long user = id("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Test therapist')",
            unique().toLowerCase());
        return therapist(user, gender);
    }

    private long therapist(long user, String gender) {
        return id("INSERT INTO treatment.therapist_profile (user_id, gender_code) VALUES (?, ?)", user, gender);
    }

    @ParameterizedTest
    @ValueSource(ints = {9, 181})
    void aTherapyTakesTenTo180Minutes(int minutes) {
        rolledBack(() -> {
            therapy(unique(), 10, 1);
            therapy(unique(), 180, 1);
        });
        refused("therapy_duration_minutes", () -> therapy(unique(), minutes, 1));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 5})
    void aTherapyNeedsOneToFourStaff(int staff) {
        rolledBack(() -> {
            therapy(unique(), 60, 1);
            therapy(unique(), 60, 4);
        });
        refused("therapy_staff_count", () -> therapy(unique(), 60, staff));
    }

    @Test
    void aTherapyNameIsUsedOnceWhateverItsCase() {
        refused("therapy_name_en_key", () -> {
            therapy("Test therapy x", 60, 1);
            therapy("TEST THERAPY X", 60, 1);
        });
        refused("therapy_name_en_not_blank", () -> therapy(" ", 60, 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "100.1", "NaN"})
    void aDefaultTemperatureIsAWarmOneInCelsius(String temperature) {
        refused("therapy_default_temperature", () -> jdbc.update(
            "UPDATE treatment.therapy SET default_temperature_c = ?::numeric WHERE id = ?", temperature, therapy()));
    }

    @Test
    void aTherapyPointsAtAPriceListItem() {
        refused("therapy_price_item_id_fkey", () -> id("INSERT INTO treatment.therapy (name_en, duration_minutes, "
            + "room_type_code, staff_count, price_item_id) VALUES ('Test', 60, 'TEST', 1, -1)"));
    }

    @Test
    void aTherapyRoomNameIsUsedOnce() {
        String sql = "INSERT INTO treatment.therapy_room (name, room_type_code) VALUES (?, 'TEST')";
        refused("therapy_room_name_key", () -> {
            id(sql, "Test room x");
            id(sql, "TEST ROOM X");
        });
        refused("therapy_room_name_not_blank", () -> id(sql, " "));
    }

    @Test
    void aTherapistHasOneProfileAndAStatedSex() {
        refused("therapist_profile_user_id_key", () -> {
            long user = id("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Test')",
                unique().toLowerCase());
            therapist(user, "FEMALE");
            therapist(user, "FEMALE");
        });
        refused("gender_code", () -> therapist(null));
    }

    @Test
    void aPackageHasDaysAndSessions() {
        refused("package_def_days", () -> packageDef(0, 1));
        refused("package_def_sessions", () -> packageDef(1, 0));
    }

    @Test
    void aPackageNameIsUsedOnceWhateverItsCase() {
        String sql = "INSERT INTO treatment.package_def (name_en, days, sessions, price_item_id) VALUES (?, 1, 1, ?)";
        refused("package_def_name_en_key", () -> {
            id(sql, "Test package x", priceItem("PACKAGE"));
            id(sql, "TEST PACKAGE X", priceItem("PACKAGE"));
        });
        refused("package_def_name_en_not_blank", () -> id(sql, " ", priceItem("PACKAGE")));
    }

    @Test
    void anEntitlementNumberIsUsedOnce() {
        refused("package_entitlement_entitlement_no_key", () -> jdbc.update(
            "UPDATE treatment.package_entitlement SET entitlement_no = 'TEST-SAME' WHERE id IN (?, ?)",
            entitlement(patient(), 1), entitlement(patient(), 1)));
    }

    @Test
    void anEntitlementHasSessionsAndAPeriod() {
        refused("package_entitlement_sessions_total", () -> entitlement(patient(), 0));
        refused("package_entitlement_period", () -> entitlement(patient(), 1, "2027-01-02", "2027-01-01"));
    }

    @Test
    void aPlanLineCoversDaysInOrderAtAKnownFrequency() {
        rolledBack(() -> {
            line(1, 1, "DAILY");
            line(1, 7, "ALTERNATE_DAYS");
            line(2, 9, "TWICE_A_WEEK");
        });
        refused("treatment_plan_line_days", () -> line(0, 1, "DAILY"));
        refused("treatment_plan_line_days", () -> line(3, 2, "DAILY"));
        refused("treatment_plan_line_frequency", () -> line(1, 2, "HOURLY"));
    }

    /** AHMS-61: a change of a plan is a new version, and the earlier ones stay as they were. */
    @Test
    void aVersionOfAPlanIsNeverChangedOrDeleted() {
        for (String sql : List.of("UPDATE treatment.treatment_plan_version SET start_date = start_date + 1 "
            + "WHERE plan_id = ?", "DELETE FROM treatment.treatment_plan_version WHERE plan_id = ?")) {
            refused("never changed or deleted", () -> jdbc.update(sql, planVersion(plan(patient()), 1, null)));
        }
        refused("never changed or deleted", () -> jdbc.update(
            "UPDATE treatment.treatment_plan_line SET to_day = 9 WHERE id = ?", line(1, 2, "DAILY")));
        refused("never changed or deleted", () -> jdbc.update(
            "DELETE FROM treatment.treatment_plan_line WHERE id = ?", line(1, 2, "DAILY")));
    }

    @Test
    void theHistoryOfPlansIsNeverEmptied() {
        for (String table : List.of("treatment_plan_version", "treatment_plan_line")) {
            refused("never changed or deleted", () -> jdbc.execute("TRUNCATE treatment." + table + " CASCADE"));
        }
    }

    /** The version is committed first, so the line comes in a later transaction. */
    @Test
    void aVersionGetsNoLinesLater() {
        long plan = planVersion(plan(patient()), 1, null);
        refused("only together with its version", () -> jdbc.update("INSERT INTO treatment.treatment_plan_line "
            + "(plan_id, version, therapy_id, from_day, to_day, frequency, start_time) VALUES (?, 1, ?, 1, 1, 'DAILY', "
            + "TIME '09:00')", plan, therapy()));
    }

    private long admission(long patient) {
        return jdbc.queryForObject("INSERT INTO ipd.admission (admission_no, patient_id, doctor_id, ward_type, "
            + "admitted_at, created_by) SELECT ?, ?, doctor_id, 'PAYING', now(), 'test' FROM opd.visit WHERE id = ? "
            + "RETURNING id", Long.class, unique(), patient, visit(patient));
    }

    @Test
    void aPlanKeepsItsPatientAndAnAdmissionOfTheirs() {
        refused("keeps its patient and admission", () -> jdbc.update(
            "UPDATE treatment.treatment_plan SET patient_id = ? WHERE id = ?", patient(), plan(patient())));
        refused("keeps its patient and admission", () -> {
            long patient = patient();
            jdbc.update("UPDATE treatment.treatment_plan SET admission_id = ? WHERE id = ?", admission(patient),
                plan(patient));
        });
        String planned = "INSERT INTO treatment.treatment_plan (patient_id, admission_id, request_key, created_by) "
            + "VALUES (?, ?, ?, 'test')";
        rolledBack(() -> {
            long patient = patient();
            jdbc.update(planned, patient, admission(patient), unique());
        });
        refused("belongs to another patient", () -> jdbc.update(planned, patient(), admission(patient()), unique()));
    }

    @Test
    void aPlanVersionCountsFromOneAndExistsOnce() {
        refused("treatment_plan_version_number", () -> planVersion(plan(patient()), 0, null));
        refused("treatment_plan_version_pkey", () -> planVersion(planVersion(plan(patient()), 1, null), 1, null));
        refused("treatment_plan_line_version_fkey", () -> id("INSERT INTO treatment.treatment_plan_line (plan_id, "
            + "version, therapy_id, from_day, to_day, frequency, start_time) VALUES (?, 2, ?, 1, 1, 'DAILY', "
            + "TIME '09:00')", planVersion(plan(patient()), 1, null), therapy()));
    }

    @Test
    void aPlanUsesAPackageOfItsOwnPatient() {
        rolledBack(() -> {
            long patient = patient();
            planVersion(plan(patient), 1, entitlement(patient, 1));
        });
        refused("another patient", () -> planVersion(plan(patient()), 1, entitlement(patient(), 1)));
    }

    @Test
    void aRequestMakesOnePlan() {
        refused("treatment_plan_request_key_key", () -> jdbc.update(
            "UPDATE treatment.treatment_plan SET request_key = 'TEST-SAME' WHERE id IN (?, ?)", plan(patient()),
            plan(patient())));
    }

    @ParameterizedTest
    @CsvSource({"SCHEDULED,false", "IN_PROGRESS,false", "DONE,false", "PARTIAL,true", "SKIPPED,true",
        "CANCELLED,true", "NO_SHOW,true"})
    void aSessionThatDidNotRunInFullSaysWhy(String status, boolean needsReason) {
        rolledBack(() -> session(patient(), status, needsReason ? "TEST" : null));
        refused("therapy_session_reason", () -> session(patient(), status, needsReason ? null : "TEST"));
    }

    @Test
    void aSessionTakesTime() {
        refused("therapy_session_duration_minutes", () -> jdbc.update(
            "UPDATE treatment.therapy_session SET duration_minutes = 0 WHERE id = ?",
            session(patient(), "SCHEDULED", null)));
    }

    @Test
    void aSessionHasAKnownStatus() {
        refused("therapy_session_status", () -> session(patient(), "LOST", null));
    }

    @Test
    void aSessionUsesAPackageOnce() {
        refused("entitlement_usage_session_id_key", () -> {
            long patient = patient();
            long session = session(patient, "DONE", null);
            use(entitlement(patient, 5), session);
            use(entitlement(patient, 5), session);
        });
    }

    @Test
    void aPackageIsNeverUsedBeyondItsSessions() {
        refused("no sessions left", () -> {
            long patient = patient();
            long entitlement = entitlement(patient, 2);
            use(entitlement, session(patient, "DONE", null));
            use(entitlement, session(patient, room(), 1, "08:00", "PARTIAL", "TEST"));
            use(entitlement, session(patient, room(), 2, "08:00", "DONE", null));
        });
    }

    /** One package session is one therapy day (AHMS-61): the sessions of a day use one together. */
    @Test
    void theSessionsOfOneDayUseOnePackageSession() {
        rolledBack(() -> {
            long patient = patient();
            long entitlement = entitlement(patient, 1);
            use(entitlement, session(patient, "DONE", null));
            assertThat(use(entitlement, session(patient, room(), 0, "10:00", "PARTIAL", "TEST"))).isPositive();
            assertThat(jdbc.update("UPDATE treatment.package_entitlement SET valid_to = valid_to + 1 WHERE id = ?",
                entitlement)).isEqualTo(1);
        });
    }

    @Test
    void onlyAGivenSessionOfTheSamePatientUsesAPackage() {
        refused("only a completed or partial session", () -> {
            long patient = patient();
            use(entitlement(patient, 1), session(patient, "SKIPPED", "TEST"));
        });
        refused("another patient", () -> use(entitlement(patient(), 1), session(patient(), "DONE", null)));
    }

    @Test
    void aRecordedUseIsNeverChangedOrDeleted() {
        refused("never changed or deleted", () -> jdbc.update(
            "UPDATE treatment.entitlement_usage SET created_by = 'x' WHERE id = ?", recordedUse()));
        refused("never changed or deleted", () -> jdbc.update(
            "DELETE FROM treatment.entitlement_usage WHERE id = ?", recordedUse()));
        refused("never changed or deleted", () -> jdbc.execute("TRUNCATE treatment.entitlement_usage"));
    }

    /** The rules of a use hold afterwards too: its session stays given, to the same patient. */
    @Test
    void aSessionThatUsedAPackageStaysGivenToThatPatient() {
        String cancel = "UPDATE treatment.therapy_session SET status = 'CANCELLED', reason_code = 'TEST' WHERE id = ?";
        refused("a session that used a package", () -> jdbc.update(cancel, usedSession()));
        refused("a session that used a package", () -> jdbc.update(
            "UPDATE treatment.therapy_session SET patient_id = ? WHERE id = ?", patient(), usedSession()));
    }

    @Test
    void aUsedPackageKeepsItsPatientAndTheSessionsAlreadyTaken() {
        String total = "UPDATE treatment.package_entitlement SET sessions_total = ? WHERE id = ?";
        rolledBack(() -> assertThat(jdbc.update(total, 1, usedEntitlement())).isEqualTo(1));
        refused("more sessions were already used", () -> {
            long entitlement = usedEntitlement();
            long patient = jdbc.queryForObject("SELECT patient_id FROM treatment.package_entitlement WHERE id = ?",
                Long.class, entitlement);
            jdbc.update("UPDATE treatment.package_entitlement SET sessions_total = 2 WHERE id = ?", entitlement);
            use(entitlement, session(patient, room(), 1, "08:00", "DONE", null));
            jdbc.update(total, 1, entitlement);
        });
        refused("a used package keeps its patient", () -> jdbc.update(
            "UPDATE treatment.package_entitlement SET patient_id = ? WHERE id = ?", patient(), usedEntitlement()));
    }

    /** AHMS-53: the days a package is valid, and its cancelling. */
    @Test
    void onlyASessionWithinItsDaysUsesAPackage() {
        refused("outside the days of the package", () -> {
            long patient = patient();
            use(entitlement(patient, 1, today(-9), today(-1)), session(patient, "DONE", null));
        });
        refused("outside the days of the package", () -> {
            long patient = patient();
            use(entitlement(patient, 1, today(1), today(9)), session(patient, "DONE", null));
        });
        rolledBack(() -> {
            long patient = patient();
            assertThat(use(entitlement(patient, 1, today(0), today(0)), session(patient, "DONE", null))).isPositive();
        });
    }

    @Test
    void aUsedSessionStaysWithinTheDaysOfItsPackage() {
        refused("a session that used a package", () -> jdbc.update(
            "UPDATE treatment.therapy_session SET starts_at = starts_at + interval '1 day' WHERE id = ?",
            usedSession()));
        refused("a used session would fall outside", () -> jdbc.update(
            "UPDATE treatment.package_entitlement SET valid_from = valid_from + 1 WHERE id = ?", usedEntitlement()));
        rolledBack(() -> assertThat(jdbc.update(
            "UPDATE treatment.package_entitlement SET valid_to = valid_to + 1 WHERE id = ?", usedEntitlement()))
            .isEqualTo(1));
    }

    @Test
    void onlyAnUnusedPackageIsCancelledAndItStaysSo() {
        rolledBack(() -> assertThat(jdbc.update(CANCEL, entitlement(patient(), 1))).isEqualTo(1));
        refused("a used package cannot be cancelled", () -> jdbc.update(CANCEL, usedEntitlement()));
        refused("the package was cancelled", () -> {
            long patient = patient();
            long entitlement = entitlement(patient, 1);
            jdbc.update(CANCEL, entitlement);
            use(entitlement, session(patient, "DONE", null));
        });
        refused("a cancelled package is never changed", () -> {
            long entitlement = entitlement(patient(), 1);
            jdbc.update(CANCEL, entitlement);
            jdbc.update("UPDATE treatment.package_entitlement SET cancelled_at = NULL, cancelled_by = NULL, "
                + "cancel_reason = NULL WHERE id = ?", entitlement);
        });
    }

    @Test
    void aCancelledPackageSaysWhoWhenAndWhy() {
        refused("package_entitlement_cancelled", () -> jdbc.update(
            "UPDATE treatment.package_entitlement SET cancelled_at = now() WHERE id = ?", entitlement(patient(), 1)));
        refused("package_entitlement_cancelled", () -> jdbc.update("UPDATE treatment.package_entitlement SET "
            + "cancelled_at = now(), cancelled_by = 'test', cancel_reason = ' ' WHERE id = ?",
            entitlement(patient(), 1)));
    }

    @Test
    void aPackageIsSoldAtAVisitOrAnAdmission() {
        refused("package_entitlement_sold_at", () -> jdbc.update(
            "UPDATE treatment.package_entitlement SET visit_id = NULL WHERE id = ?", entitlement(patient(), 1)));
    }

    @Test
    void aPackageIsSoldAtAVisitOrAdmissionOfItsPatient() {
        String sold = "of its own patient";
        refused(sold, () -> jdbc.update("UPDATE treatment.package_entitlement SET visit_id = ? WHERE id = ?",
            visit(patient()), entitlement(patient(), 1)));
        String admitted = "UPDATE treatment.package_entitlement SET visit_id = NULL, admission_id = ? WHERE id = ?";
        refused(sold, () -> jdbc.update(admitted, admission(patient()), entitlement(patient(), 1)));
        rolledBack(() -> {
            long patient = patient();
            jdbc.update(admitted, admission(patient), entitlement(patient, 1));
        });
    }

    @Test
    void aRequestSellsOnePackage() {
        refused("package_entitlement_request_key_key", () -> jdbc.update(
            "UPDATE treatment.package_entitlement SET request_key = 'TEST-SAME' WHERE id IN (?, ?)",
            entitlement(patient(), 1), entitlement(patient(), 1)));
    }

    private long usedSession() {
        return jdbc.queryForObject("SELECT session_id FROM treatment.entitlement_usage WHERE id = ?", Long.class,
            recordedUse());
    }

    private long usedEntitlement() {
        return jdbc.queryForObject("SELECT entitlement_id FROM treatment.entitlement_usage WHERE id = ?", Long.class,
            recordedUse());
    }

    private long recordedUse() {
        long patient = patient();
        return use(entitlement(patient, 2), session(patient, "DONE", null));
    }

    @Test
    void salesPlansAndSessionsAreNeverDeleted() {
        refused("rows are never deleted", () -> jdbc.update("DELETE FROM treatment.package_entitlement WHERE id = ?",
            entitlement(patient(), 1)));
        refused("rows are never deleted", () -> jdbc.update("DELETE FROM treatment.treatment_plan WHERE id = ?",
            plan(patient())));
        refused("rows are never deleted", () -> jdbc.update("DELETE FROM treatment.therapy_session WHERE id = ?",
            session(patient(), "SCHEDULED", null)));
    }

    /** AHMS-65: a session of 60 minutes with a buffer of 15 holds its room and therapist until 09:15. */
    @Test
    void aRoomHoldsOneSessionAtATime() {
        rolledBack(() -> {
            long room = room();
            booked(patient(), room, "08:00");
            assertThat(booked(patient(), room, "09:15")).isPositive();
        });
        refused("therapy_session_room_no_overlap", () -> {
            long room = room();
            booked(patient(), room, "08:00");
            booked(patient(), room, "09:14");
        });
    }

    @Test
    void aTherapistGivesOneSessionAtATime() {
        rolledBack(() -> {
            long therapist = therapist("MALE");
            assign(booked(patient(), room(), "08:00"), therapist);
            assertThat(assign(booked(patient(), room(), "09:15"), therapist)).isPositive();
        });
        refused("session_therapist_no_overlap", () -> {
            long therapist = therapist("MALE");
            assign(booked(patient(), room(), "08:00"), therapist);
            assign(booked(patient(), room(), "09:14"), therapist);
        });
    }

    /** The buffer is for the room and the therapist, so a patient may go on to the next therapy. */
    @Test
    void aPatientHasOneSessionAtATime() {
        rolledBack(() -> {
            long patient = patient();
            booked(patient, room(), "08:00");
            assertThat(booked(patient, room(), "09:00")).isPositive();
        });
        refused("therapy_session_patient_no_overlap", () -> {
            long patient = patient();
            booked(patient, room(), "08:00");
            booked(patient, room(), "08:59");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"SKIPPED", "CANCELLED", "NO_SHOW"})
    void aSessionThatDoesNotHappenFreesItsTime(String status) {
        rolledBack(() -> {
            long patient = patient();
            long room = room();
            long therapist = therapist("MALE");
            to(status, assign(booked(patient, room, "08:00"), therapist));
            assertThat(assign(booked(patient, room, "08:00"), therapist)).isPositive();
        });
    }

    /** Moving a session must not slip past the therapist's other bookings. */
    @Test
    void aMovedSessionMovesItsTherapistsToo() {
        refused("session_therapist_no_overlap", () -> {
            long therapist = therapist("MALE");
            assign(booked(patient(), room(), "08:00"), therapist);
            long later = assign(booked(patient(), room(), "12:00"), therapist);
            jdbc.update("UPDATE treatment.therapy_session SET starts_at = starts_at - interval '3 hours' "
                + "WHERE id = ?", later);
        });
    }

    @Test
    void aBufferIsNotNegative() {
        refused("therapy_session_buffer_minutes", () -> jdbc.update(
            "UPDATE treatment.therapy_session SET buffer_minutes = -1 WHERE id = ?",
            session(patient(), "SCHEDULED", null)));
    }

    /** Every pair of states: only the ones of the lifecycle (C24) are allowed. */
    @Test
    void aSessionFollowsItsLifecycle() {
        List<String> states = List.of("SCHEDULED", "IN_PROGRESS", "DONE", "PARTIAL", "SKIPPED", "CANCELLED",
            "NO_SHOW");
        List<String> allowed = List.of("SCHEDULED-IN_PROGRESS", "SCHEDULED-SKIPPED", "SCHEDULED-CANCELLED",
            "SCHEDULED-NO_SHOW", "IN_PROGRESS-DONE", "IN_PROGRESS-PARTIAL", "IN_PROGRESS-SKIPPED");
        for (String from : states) {
            for (String to : states) {
                Runnable change = () -> to(to, session(patient(), from,
                    List.of("PARTIAL", "SKIPPED", "CANCELLED", "NO_SHOW").contains(from) ? "TEST" : null));
                if (from.equals(to) || allowed.contains(from + "-" + to)) {
                    rolledBack(change);
                } else {
                    refused("a session cannot go from " + from + " to " + to, change);
                }
            }
        }
    }

    @Test
    void aSessionFollowsAPlanOfItsPatientAndTherapy() {
        String follow = "UPDATE treatment.therapy_session s SET plan_line_id = l.id, therapy_id = l.therapy_id, "
            + "patient_id = p.patient_id FROM treatment.treatment_plan_line l JOIN treatment.treatment_plan p "
            + "ON p.id = l.plan_id WHERE l.id = ? AND s.id = ?";
        rolledBack(() -> assertThat(jdbc.update(follow, line(1, 2, "DAILY"), session(patient(), "SCHEDULED", null)))
            .isEqualTo(1));
        for (String other : List.of("patient_id = " + "(SELECT max(id) FROM patient.patient)",
                "therapy_id = (SELECT max(id) FROM treatment.therapy)")) {
            refused("another patient or therapy", () -> {
                long session = session(patient(), "SCHEDULED", null);
                jdbc.update(follow, line(1, 2, "DAILY"), session);
                patient();
                therapy();
                jdbc.update("UPDATE treatment.therapy_session SET " + other + " WHERE id = ?", session);
            });
        }
    }

    private long started(int systolic, int diastolic) {
        long session = session(patient(), "SCHEDULED", null);
        jdbc.update("INSERT INTO treatment.session_record (session_id, bp_systolic, bp_diastolic, started_at, "
            + "started_by) VALUES (?, ?, ?, now(), 'test')", session, systolic, diastolic);
        return session;
    }

    @Test
    void aBloodPressureIsPossible() {
        rolledBack(() -> started(120, 80));
        for (int[] pressure : new int[][] {{80, 80}, {301, 80}, {80, 0}}) {
            refused("session_record_bp", () -> started(pressure[0], pressure[1]));
        }
    }

    @Test
    void aStartAndAnEndAreRecordedInFull() {
        String insert = "INSERT INTO treatment.session_record (session_id, %s) VALUES (?, %s)";
        refused("session_record_start_complete", () -> jdbc.update(insert.formatted("started_at, started_by",
            "now(), 'test'"), session(patient(), "SCHEDULED", null)));
        refused("session_record_end_complete", () -> jdbc.update(insert.formatted("ended_at", "now()"),
            session(patient(), "SCHEDULED", null)));
        refused("session_record_not_empty", () -> jdbc.update(insert.formatted("rule_missed", "NULL"),
            session(patient(), "SCHEDULED", null)));
        refused("session_record_rule_missed", () -> jdbc.update(insert.formatted(
            "ended_at, ended_by, closed_at, rule_missed", "now(), 'test', now(), 'OTHER'"),
            session(patient(), "SCHEDULED", null)));
    }

    @Test
    void aSessionRecordIsEndedOnceAndNeverChangedOrDeleted() {
        String end = "UPDATE treatment.session_record SET ended_at = now(), ended_by = 'test', closed_at = now() "
            + "WHERE session_id = ?";
        rolledBack(() -> assertThat(jdbc.update(end, started(120, 80))).isEqualTo(1));
        refused("ended once and never changed", () -> {
            long session = started(120, 80);
            jdbc.update(end, session);
            jdbc.update(end, session);
        });
        refused("ended once and never changed", () -> jdbc.update(
            "UPDATE treatment.session_record SET bp_systolic = 130 WHERE session_id = ?", started(120, 80)));
        refused("never deleted", () -> jdbc.update("DELETE FROM treatment.session_record WHERE session_id = ?",
            started(120, 80)));
        String tick = "INSERT INTO treatment.session_pre_check (session_id, check_code) VALUES (?, 'TEST')";
        refused("a pre-check is never changed", () -> {
            jdbc.update(tick, started(120, 80));
            jdbc.update("UPDATE treatment.session_pre_check SET check_code = 'B' WHERE check_code = 'TEST'");
        });
        refused("never deleted", () -> {
            jdbc.update(tick, started(120, 80));
            jdbc.update("DELETE FROM treatment.session_pre_check WHERE check_code = 'TEST'");
        });
    }

    /** The hospital supplies the room types and oils, so the lists start empty. */
    @Test
    void theRoomTypeAndOilListsExist() {
        assertThat(jdbc.queryForList("SELECT list_key FROM core.ref_list WHERE list_key LIKE 'therapy_%'",
            String.class)).containsExactlyInAnyOrder("therapy_room_type", "therapy_oil");
    }

    /** Without the lock on the package, both would count the sessions before the other's use is committed. */
    @Test
    void twoSessionsEndingTogetherCannotBothTakeTheLastOne() throws Exception {
        long patient = patient();
        long entitlement = entitlement(patient, 1);
        long first = session(patient, "DONE", null);
        long second = session(patient, room(), 1, "08:00", "DONE", null);
        assertThatThrownBy(() -> whileUncommitted(() -> use(entitlement, first), () -> use(entitlement, second)))
            .rootCause().hasMessageContaining("the package has no sessions left");
    }

    /** Without the lock on the session, the change would not see the use that is being recorded. */
    @Test
    void aSessionCannotBeMovedWhileItsUseIsBeingRecorded() throws Exception {
        long patient = patient();
        long other = patient();
        long entitlement = entitlement(patient, 1);
        long session = session(patient, "DONE", null);
        assertThatThrownBy(() -> whileUncommitted(() -> use(entitlement, session), () -> jdbc.update(
            "UPDATE treatment.therapy_session SET patient_id = ? WHERE id = ?", other, session)))
            .rootCause().hasMessageContaining("a session that used a package stays completed or partial");
    }

    /**
     * Runs {@code second} on another connection while {@code first} is done but not committed, and commits
     * {@code first} once {@code second} waits for a lock or has gone through without one.
     */
    private void whileUncommitted(Runnable first, Runnable second) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> later = transactions.execute(status -> {
                first.run();
                int holder = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                Future<?> started = pool.submit(second);
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (!started.isDone() && !jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_stat_activity "
                        + "WHERE ? = ANY (pg_blocking_pids(pid)))", Boolean.class, holder)) {
                    assertThat(System.nanoTime()).as("the second change neither waits nor ends").isLessThan(end);
                }
                return started;
            });
            later.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }
}
