package com.zettab.ahms.opd;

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
            String token = "INSERT INTO opd.queue_token (visit_id, token_no, token_date) VALUES (?, ?, current_date)";
            jdbc.update(token, visit, "IT-001");
            jdbc.update(token, visit, "IT-002");
        }, "queue_token_visit_id_key");
    }
}
