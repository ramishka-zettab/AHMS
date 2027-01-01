package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.List;
import java.util.UUID;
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

    private long session(long patient, String status, String reason) {
        return id("INSERT INTO treatment.therapy_session (patient_id, therapy_id, starts_at, duration_minutes, status, "
            + "reason_code, created_by) VALUES (?, ?, now(), 60, ?, ?, 'test')", patient, therapy(), status, reason);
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
            use(entitlement, onDay(session(patient, "PARTIAL", "TEST"), 1));
            use(entitlement, onDay(session(patient, "DONE", null), 2));
        });
    }

    /** One package session is one therapy day (AHMS-61): the sessions of a day use one together. */
    @Test
    void theSessionsOfOneDayUseOnePackageSession() {
        rolledBack(() -> {
            long patient = patient();
            long entitlement = entitlement(patient, 1);
            use(entitlement, session(patient, "DONE", null));
            assertThat(use(entitlement, session(patient, "PARTIAL", "TEST"))).isPositive();
            assertThat(jdbc.update("UPDATE treatment.package_entitlement SET valid_to = valid_to + 1 WHERE id = ?",
                entitlement)).isEqualTo(1);
        });
    }

    /** Moves a session some days on, before it uses a package. */
    private long onDay(long session, int plusDays) {
        jdbc.update("UPDATE treatment.therapy_session SET starts_at = now() + ? * interval '1 day' WHERE id = ?",
            plusDays, session);
        return session;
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
        rolledBack(() -> assertThat(jdbc.update(cancel, session(patient(), "DONE", null))).isEqualTo(1));
        rolledBack(() -> assertThat(jdbc.update("UPDATE treatment.therapy_session SET status = 'PARTIAL', "
            + "reason_code = 'TEST' WHERE id = ?", usedSession())).isEqualTo(1));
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
            use(entitlement, onDay(session(patient, "DONE", null), 1));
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

    /** The hospital supplies the room types and oils, so the lists start empty. */
    @Test
    void theRoomTypeAndOilListsExist() {
        assertThat(jdbc.queryForList("SELECT list_key FROM core.ref_list WHERE list_key LIKE 'therapy_%'",
            String.class)).containsExactlyInAnyOrder("therapy_room_type", "therapy_oil");
    }
}
