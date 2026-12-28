package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-84: the rules the opd tables hold on their own. Every test is rolled back. */
class OpdSchemaIT extends PostgresIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    private long patient;
    private long doctor;

    private void rolledBack(Runnable test) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            patient = OpdFixtures.patient(jdbc, "PAYING", "ACTIVE");
            doctor = OpdFixtures.doctor(jdbc, true);
            test.run();
        });
    }

    /** A failed statement aborts the PostgreSQL transaction, so each rejection gets its own. */
    private void rejected(Runnable statement, String reason) {
        rolledBack(() -> assertThatThrownBy(statement::run).hasMessageContaining(reason));
    }

    private long visit(String status, String type) {
        boolean done = status.equals("COMPLETED") || status.equals("BILLED");
        return jdbc.queryForObject("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, visit_type, "
            + "status, source, created_by, completed_at, consultation_amount) VALUES (?, ?, ?, current_date, ?, ?, "
            + "'WALK_IN', 'it', CASE WHEN ? THEN now() END, CASE WHEN ? THEN 0 END) RETURNING id", Long.class,
            "IT-" + UUID.randomUUID().toString().substring(0, 12), patient, doctor, type, status, done, done);
    }

    private void set(long visitId, String assignment) {
        jdbc.update("UPDATE opd.visit SET " + assignment + " WHERE id = " + visitId);
    }

    @Test
    void aPatientHasOneOpenVisitPerDay() {
        rejected(() -> {
            visit("OPEN", "PAYING");
            visit("IN_CONSULTATION", "PAYING");
        }, "visit_one_open_per_day");
    }

    @Test
    void aVisitTypeAndStatusAreFixedSets() {
        rejected(() -> visit("OPEN", "FREE"), "visit_visit_type");
        rejected(() -> visit("WAITING", "PAYING"), "visit_status");
    }

    @Test
    void aFinishedVisitCannotBeChanged() {
        rejected(() -> set(visit("COMPLETED", "PAYING"), "visit_type = 'NON_PAYING'"), "visit is finished");
        rejected(() -> set(visit("COMPLETED", "PAYING"), "status = 'OPEN', completed_at = NULL, "
            + "consultation_amount = NULL"), "visit is finished");
    }

    @Test
    void aCompletedVisitCanOnlyBecomeBilled() {
        rolledBack(() -> assertThatCode(() -> set(visit("COMPLETED", "PAYING"), "status = 'BILLED'"))
            .doesNotThrowAnyException());
        rejected(() -> set(visit("COMPLETED", "PAYING"), "status = 'BILLED', consultation_amount = 1"),
            "visit is finished");
    }

    @Test
    void theIdentityOfAVisitNeverChangesAndItIsNeverDeleted() {
        rejected(() -> set(visit("OPEN", "PAYING"), "visit_date = current_date - 1"), "cannot change");
        rejected(() -> jdbc.update("DELETE FROM opd.visit WHERE id = ?", visit("OPEN", "PAYING")),
            "cannot be deleted");
    }

    @Test
    void anAppointmentSourceNeedsItsAppointment() {
        rejected(() -> jdbc.update("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, visit_type, "
            + "status, source, created_by) VALUES ('IT-X', ?, ?, current_date, 'PAYING', 'OPEN', 'APPOINTMENT', 'it')",
            patient, doctor), "visit_source_appointment");
    }

    private long appointment(String status) {
        return jdbc.queryForObject("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, status, "
            + "created_by) VALUES (?, ?, now(), ?, 'it') RETURNING id", Long.class, patient, doctor, status);
    }

    private void insertVisit(String number, String columns, String values) {
        jdbc.update("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, visit_type, created_by, "
            + columns + ") VALUES ('" + number + "', ?, ?, current_date, 'PAYING', 'it', " + values + ")",
            patient, doctor);
    }

    @Test
    void visitNumbersAndAppointmentsAreUsedOnce() {
        String done = "status, source, completed_at, consultation_amount";
        String doneValues = "'COMPLETED', 'WALK_IN', now(), 0";
        rejected(() -> {
            insertVisit("IT-SAME", done, doneValues);
            insertVisit("IT-SAME", done, doneValues);
        }, "visit_visit_no_key");
        rejected(() -> {
            long id = appointment("ARRIVED");
            String values = "'COMPLETED', 'APPOINTMENT', now(), 0, " + id;
            insertVisit("IT-A", done + ", appointment_id", values);
            insertVisit("IT-B", done + ", appointment_id", values);
        }, "visit_appointment_id_key");
    }

    @Test
    void sourceCompletionAndAmountAreChecked() {
        rejected(() -> insertVisit("IT-C", "status, source", "'OPEN', 'PHONE'"), "visit_source");
        rejected(() -> insertVisit("IT-D", "status, source", "'COMPLETED', 'WALK_IN'"), "visit_completion");
        rejected(() -> insertVisit("IT-E", "status, source, consultation_amount", "'OPEN', 'WALK_IN', 0"),
            "visit_completion");
        rejected(() -> insertVisit("IT-F", "status, source, completed_at, consultation_amount",
            "'COMPLETED', 'WALK_IN', now(), -1"), "visit_consultation_amount");
    }

    @Test
    void visitsCannotBeTruncated() {
        rejected(() -> jdbc.execute("TRUNCATE opd.visit CASCADE"), "cannot be deleted");
    }

    @Test
    void doctorSessionLeaveAppointmentAndTokenKeys() {
        rejected(() -> jdbc.update("INSERT INTO opd.doctor_profile (user_id, registration_number) "
            + "SELECT user_id, 'IT-2' FROM opd.doctor_profile WHERE id = ?", doctor), "doctor_profile_user_id_key");
        rejected(() -> jdbc.update("INSERT INTO opd.doctor_profile (user_id, registration_number) VALUES (?, ' ')",
            OpdFixtures.user(jdbc)), "doctor_profile_registration_number");
        rejected(() -> {
            String session = "INSERT INTO opd.schedule (doctor_id, weekday, start_time, end_time) "
                + "VALUES (?, 1, '09:00', '10:00')";
            jdbc.update(session, doctor);
            jdbc.update(session, doctor);
        }, "schedule_start_key");
        rejected(() -> jdbc.update("INSERT INTO opd.leave (doctor_id, from_date, to_date, reason) "
            + "VALUES (?, current_date, current_date, ' ')", doctor), "leave_reason");
        rejected(() -> appointment("LATE"), "appointment_status");
        rejected(() -> {
            token(visit("COMPLETED", "PAYING"), "IT-009");
            token(visit("COMPLETED", "PAYING"), "IT-009");
        }, "queue_token_number_key");
    }

    private void token(long visitId, String number) {
        jdbc.update("INSERT INTO opd.queue_token (visit_id, doctor_id, token_no, token_date, arrived_at) "
            + "VALUES (?, ?, ?, current_date, now())", visitId, doctor, number);
    }

    @Test
    void queueStateIsChecked() {
        String set = "UPDATE opd.queue_token SET ";
        rejected(() -> {
            token(visit("OPEN", "PAYING"), "IT-101");
            jdbc.update(set + "status = 'GONE', called_at = now() WHERE token_no = 'IT-101'");
        }, "queue_token_status");
        rejected(() -> {
            token(visit("OPEN", "PAYING"), "IT-102");
            jdbc.update(set + "status = 'CALLED' WHERE token_no = 'IT-102'");
        }, "queue_token_times");
        rejected(() -> {
            token(visit("COMPLETED", "PAYING"), "IT-103");
            token(visit("COMPLETED", "PAYING"), "IT-104");
            jdbc.update(set + "status = 'CALLED', called_at = now() WHERE token_no IN ('IT-103', 'IT-104')");
        }, "queue_token_one_called_key");
    }

    @Test
    void scheduleLeaveAppointmentAndTokenRules() {
        rejected(() -> jdbc.update("INSERT INTO opd.schedule (doctor_id, weekday, start_time, end_time) "
            + "VALUES (?, 1, '10:00', '09:00')", doctor), "schedule_times");
        rejected(() -> jdbc.update("INSERT INTO opd.schedule (doctor_id, weekday, start_time, end_time) "
            + "VALUES (?, 8, '09:00', '10:00')", doctor), "schedule_weekday");
        rejected(() -> jdbc.update("INSERT INTO opd.leave (doctor_id, from_date, to_date, reason) "
            + "VALUES (?, current_date, current_date - 1, 'x')", doctor), "leave_dates");
        rejected(() -> jdbc.update("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, status, "
            + "created_by) VALUES (?, ?, now(), 'CANCELLED', 'it')", patient, doctor), "appointment_cancel_reason");
        rejected(() -> {
            long visit = visit("OPEN", "PAYING");
            token(visit, "IT-001");
            token(visit, "IT-002");
        }, "queue_token_visit_id_key");
    }
}
