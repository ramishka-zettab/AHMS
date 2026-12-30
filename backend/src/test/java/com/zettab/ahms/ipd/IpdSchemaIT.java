package com.zettab.ahms.ipd;

import static com.zettab.ahms.ipd.IpdTestData.admission;
import static com.zettab.ahms.ipd.IpdTestData.allocate;
import static com.zettab.ahms.ipd.IpdTestData.bed;
import static com.zettab.ahms.ipd.IpdTestData.bedOfKind;
import static com.zettab.ahms.ipd.IpdTestData.code;
import static com.zettab.ahms.ipd.IpdTestData.room;
import static com.zettab.ahms.ipd.IpdTestData.ward;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Constraints and triggers of the inpatient tables (AHMS-73), with synthetic data only. */
class IpdSchemaIT extends PostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    /** One admission in one bed, inside the calling transaction. */
    private record Stay(long patient, long doctor, long admission, long bed, long allocation) {
    }

    private Stay stay() {
        long patient = IpdTestData.patient(jdbc);
        long doctor = IpdTestData.doctor(jdbc);
        long admission = admission(jdbc, patient, doctor, "PAYING");
        long bed = bedOfKind(jdbc, "PAYING");
        return new Stay(patient, doctor, admission, bed, allocate(jdbc, admission, bed));
    }

    /** Runs in a transaction that is always rolled back; deferred rules are checked as at a commit. */
    private void rolledBack(Runnable body) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
            jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");
        });
    }

    private void refused(String expected, Runnable body) {
        assertThatThrownBy(() -> rolledBack(body)).hasMessageContaining(expected);
    }

    private void close(long allocation) {
        jdbc.update("UPDATE ipd.bed_allocation SET during = tstzrange(lower(during), clock_timestamp()) WHERE id = ?",
            allocation);
    }

    private void discharge(long admission) {
        jdbc.update("UPDATE ipd.admission SET status = 'DISCHARGED', discharged_at = now() WHERE id = ?", admission);
    }

    private void move(long admission, long from, long to) {
        jdbc.update("INSERT INTO ipd.bed_move (admission_id, from_allocation_id, to_allocation_id, moved_by) "
            + "VALUES (?, ?, ?, 'test')", admission, from, to);
    }

    @Test
    void aBedNeverHasTwoActiveAllocations() {
        refused("bed_allocation_bed_no_overlap", () -> {
            Stay first = stay();
            allocate(jdbc, admission(jdbc, IpdTestData.patient(jdbc), first.doctor(), "PAYING"), first.bed());
        });
    }

    @Test
    void anAdmissionNeverHasTwoBedsAtOnce() {
        refused("bed_allocation_admission_no_overlap", () -> {
            Stay stay = stay();
            allocate(jdbc, stay.admission(), bedOfKind(jdbc, "PAYING"));
        });
    }

    @Test
    void aPatientHasOneOpenAdmission() {
        refused("admission_one_open_per_patient", () -> {
            Stay stay = stay();
            admission(jdbc, stay.patient(), stay.doctor(), "PAYING");
        });
    }

    @Test
    void aBedIsOfferedOnlyToItsKindOfPatient() {
        refused("ward kind does not match", () -> {
            long admission = admission(jdbc, IpdTestData.patient(jdbc), IpdTestData.doctor(jdbc), "PAYING");
            allocate(jdbc, admission, bedOfKind(jdbc, "NON_PAYING"));
        });
    }

    @Test
    void anAllocationStartsOpenEnded() {
        refused("must start open-ended", () -> {
            long admission = admission(jdbc, IpdTestData.patient(jdbc), IpdTestData.doctor(jdbc), "PAYING");
            jdbc.update("INSERT INTO ipd.bed_allocation (admission_id, bed_id, during, created_by) "
                + "VALUES (?, ?, tstzrange(now(), now() + interval '1 day'), 'test')",
                admission, bedOfKind(jdbc, "PAYING"));
        });
    }

    @Test
    void aBedIsNotReleasedWithoutADischargeOrAMove() {
        refused("released only by a discharge or a recorded bed move", () -> close(stay().allocation()));
    }

    @Test
    void aDischargeReleasesTheBedForTheNextPatient() {
        rolledBack(() -> {
            Stay stay = stay();
            discharge(stay.admission());
            close(stay.allocation());
            allocate(jdbc, admission(jdbc, IpdTestData.patient(jdbc), stay.doctor(), "PAYING"), stay.bed());
        });
    }

    @Test
    void aDischargedAdmissionHoldsNoBed() {
        refused("still holds a bed", () -> discharge(stay().admission()));
    }

    @Test
    void aDischargedAdmissionGetsNoBedAndStaysDischarged() {
        refused("not an open admission", () -> {
            Stay stay = stay();
            discharge(stay.admission());
            close(stay.allocation());
            allocate(jdbc, stay.admission(), bedOfKind(jdbc, "PAYING"));
        });
        refused("admission is closed", () -> {
            Stay stay = stay();
            discharge(stay.admission());
            jdbc.update("UPDATE ipd.admission SET status = 'ADMITTED', discharged_at = NULL WHERE id = ?",
                stay.admission());
        });
    }

    @Test
    void aRecordedMoveReleasesTheOldBed() {
        rolledBack(() -> {
            Stay stay = stay();
            close(stay.allocation());
            long next = allocate(jdbc, stay.admission(), bedOfKind(jdbc, "PAYING"));
            move(stay.admission(), stay.allocation(), next);
        });
    }

    @Test
    void aMoveClosesTheBedItLeavesAndStaysInOneAdmission() {
        refused("bed_move_from_fk", () -> {
            Stay stay = stay();
            Stay other = stay();
            move(stay.admission(), other.allocation(), stay.allocation());
        });
    }

    @Test
    void aMoveGoesFromAClosedAllocationToALaterOne() {
        // Pointing a move back at an earlier allocation would free the bed and give the patient no new one.
        refused("to a later one", () -> {
            Stay stay = stay();
            close(stay.allocation());
            long next = allocate(jdbc, stay.admission(), bedOfKind(jdbc, "PAYING"));
            move(stay.admission(), stay.allocation(), next);
            close(next);
            move(stay.admission(), next, stay.allocation());
        });
        refused("to a later one", () -> {
            Stay stay = stay();
            close(stay.allocation());
            long next = allocate(jdbc, stay.admission(), bedOfKind(jdbc, "PAYING"));
            move(stay.admission(), stay.allocation(), next);
            move(stay.admission(), next, stay.allocation());
        });
    }

    @Test
    void aClosedOrMovedAllocationCannotBeChanged() {
        refused("only closing an open allocation", () -> {
            Stay stay = stay();
            jdbc.update("UPDATE ipd.bed_allocation SET bed_id = ? WHERE id = ?",
                bedOfKind(jdbc, "PAYING"), stay.allocation());
        });
        refused("only closing an open allocation", () -> {
            Stay stay = stay();
            discharge(stay.admission());
            close(stay.allocation());
            close(stay.allocation());
        });
    }

    @Test
    void inpatientHistoryIsNeverDeleted() {
        refused("cannot be deleted", () -> jdbc.update("DELETE FROM ipd.bed_allocation WHERE id = ?",
            stay().allocation()));
        refused("cannot be deleted", () -> jdbc.update("DELETE FROM ipd.admission WHERE id = ?", stay().admission()));
        refused("cannot be deleted", () -> jdbc.execute("TRUNCATE ipd.bed_move"));
        refused("cannot be deleted", () -> jdbc.execute("TRUNCATE ipd.leave"));
    }

    @Test
    void anAdmissionKeepsItsNumberPatientAndStart() {
        refused("cannot change", () -> jdbc.update("UPDATE ipd.admission SET patient_id = ? WHERE id = ?",
            IpdTestData.patient(jdbc), stay().admission()));
    }

    @Test
    void anAdmissionNumberIsIssuedOnce() {
        refused("admission_admission_no_key", () -> {
            Stay stay = stay();
            jdbc.update("INSERT INTO ipd.admission (admission_no, patient_id, doctor_id, ward_type, admitted_at, "
                + "created_by) SELECT admission_no, ?, doctor_id, ward_type, now(), 'test' FROM ipd.admission "
                + "WHERE id = ?", IpdTestData.patient(jdbc), stay.admission());
        });
    }

    @Test
    void aPayingRoomHasOneActiveBed() {
        refused("paying room has one bed", () -> {
            long room = room(jdbc, ward(jdbc, "PAYING"));
            bed(jdbc, room);
            bed(jdbc, room);
        });
        rolledBack(() -> {
            long room = room(jdbc, ward(jdbc, "NON_PAYING"));
            bed(jdbc, room);
            bed(jdbc, room);
        });
    }

    @Test
    void theLayoutKeepsItsPlace() {
        refused("ward code and kind cannot change", () -> jdbc.update(
            "UPDATE ipd.ward SET ward_type = 'NON_PAYING' WHERE id = ?", ward(jdbc, "PAYING")));
        refused("a room stays in its ward", () -> jdbc.update("UPDATE ipd.room SET ward_id = ? WHERE id = ?",
            ward(jdbc, "PAYING"), room(jdbc, ward(jdbc, "PAYING"))));
        refused("a bed stays in its room", () -> jdbc.update("UPDATE ipd.bed SET room_id = ? WHERE id = ?",
            room(jdbc, ward(jdbc, "PAYING")), bedOfKind(jdbc, "PAYING")));
    }

    @Test
    void fixedValuesAreChecked() {
        refused("ward_ward_type", () -> ward(jdbc, "FREE"));
        refused("bed_state", () -> jdbc.update("UPDATE ipd.bed SET state = 'BROKEN' WHERE id = ?",
            bedOfKind(jdbc, "PAYING")));
        refused("admission_discharge", () -> jdbc.update(
            "UPDATE ipd.admission SET status = 'DISCHARGED' WHERE id = ?", stay().admission()));
        refused("ward_code_key", () -> {
            String code = code();
            for (int i = 0; i < 2; i++) {
                jdbc.update("INSERT INTO ipd.ward (code, name, ward_type) VALUES (?, 'Test ward', 'PAYING')", code);
            }
        });
    }

    @Test
    void anAdmissionHasOneOpenLeaveWithSensibleTimes() {
        String leave = "INSERT INTO ipd.leave (admission_id, left_at, expected_return_at, reason, recorded_by) "
            + "VALUES (?, now(), now() + ?::interval, 'Home visit', 'test')";
        refused("leave_one_open_per_admission", () -> {
            Stay stay = stay();
            jdbc.update(leave, stay.admission(), "1 day");
            jdbc.update(leave, stay.admission(), "1 day");
        });
        refused("leave_expected_return", () -> jdbc.update(leave, stay().admission(), "-1 day"));
    }

    @Test
    void anAllocationIsClosedNoLaterThanNow() {
        for (String end : new String[] {"'infinity'", "now() + interval '1 day'"}) {
            refused("an allocation is closed no later than now", () -> {
                Stay stay = stay();
                discharge(stay.admission());
                jdbc.update("UPDATE ipd.bed_allocation SET during = tstzrange(lower(during), " + end
                    + ") WHERE id = ?", stay.allocation());
            });
        }
    }

    @Test
    void anAllocationDoesNotStartInTheFuture() {
        refused("cannot start in the future", () -> {
            long admission = admission(jdbc, IpdTestData.patient(jdbc), IpdTestData.doctor(jdbc), "PAYING");
            jdbc.update("INSERT INTO ipd.bed_allocation (admission_id, bed_id, during, created_by) "
                + "VALUES (?, ?, tstzrange(now() + interval '1 day', NULL), 'test')",
                admission, bedOfKind(jdbc, "PAYING"));
        });
    }

    @Test
    void anOccupiedBedStaysActive() {
        refused("an occupied bed cannot be deactivated",
            () -> jdbc.update("UPDATE ipd.bed SET active = false WHERE id = ?", stay().bed()));
    }

    @Test
    void onlyABedInUseIsAllocated() {
        for (String deactivate : new String[] {
                "UPDATE ipd.bed SET active = false WHERE id = ?",
                "UPDATE ipd.room SET active = false WHERE id = (SELECT room_id FROM ipd.bed WHERE id = ?)",
                "UPDATE ipd.ward SET active = false WHERE id = (SELECT r.ward_id FROM ipd.room r "
                    + "JOIN ipd.bed b ON b.room_id = r.id WHERE b.id = ?)"}) {
            refused("is not in use", () -> {
                long admission = admission(jdbc, IpdTestData.patient(jdbc), IpdTestData.doctor(jdbc), "PAYING");
                long bed = bedOfKind(jdbc, "PAYING");
                jdbc.update(deactivate, bed);
                allocate(jdbc, admission, bed);
            });
        }
    }

    @Test
    void aChangeOfKindComesWithAMoveToAWardOfThatKind() {
        String change = "UPDATE ipd.admission SET ward_type = 'NON_PAYING' WHERE id = ?";
        refused("ward kind does not match", () -> jdbc.update(change, stay().admission()));
        rolledBack(() -> {
            Stay stay = stay();
            jdbc.update(change, stay.admission());
            close(stay.allocation());
            move(stay.admission(), stay.allocation(),
                allocate(jdbc, stay.admission(), bedOfKind(jdbc, "NON_PAYING")));
        });
    }

    private long onLeave(long admission) {
        return jdbc.queryForObject("INSERT INTO ipd.leave (admission_id, left_at, reason, recorded_by) "
            + "VALUES (?, now(), 'Home visit', 'test') RETURNING id", Long.class, admission);
    }

    @Test
    void leaveHistoryIsNotRewritten() {
        String back = "UPDATE ipd.leave SET returned_at = now() + interval '1 hour' WHERE id = ?";
        rolledBack(() -> jdbc.update(back, onLeave(stay().admission())));
        refused("only the return of an open leave", () -> {
            long leave = onLeave(stay().admission());
            jdbc.update("UPDATE ipd.leave SET admission_id = ? WHERE id = ?", stay().admission(), leave);
        });
        refused("only the return of an open leave", () -> {
            long leave = onLeave(stay().admission());
            jdbc.update(back, leave);
            jdbc.update("UPDATE ipd.leave SET returned_at = NULL WHERE id = ?", leave);
        });
    }

    @Test
    void aDischargedAdmissionGoesOnNoLeave() {
        refused("not an open admission", () -> {
            Stay stay = stay();
            discharge(stay.admission());
            close(stay.allocation());
            onLeave(stay.admission());
        });
    }

    @Test
    void theOwnerHasNoRightToDeleteHistory() {
        assertThat(jdbc.queryForList("SELECT table_name || ' ' || privilege_type FROM "
            + "information_schema.role_table_grants WHERE table_schema = 'ipd' AND grantee = current_user "
            + "AND table_name IN ('admission', 'bed_allocation', 'bed_move', 'leave') "
            + "AND privilege_type IN ('DELETE', 'TRUNCATE')", String.class)).isEmpty();
    }

    @Test
    void theRoomAndWardOfAnOccupiedBedStayInUse() {
        refused("an occupied room cannot be deactivated", () -> jdbc.update(
            "UPDATE ipd.room SET active = false WHERE id = (SELECT room_id FROM ipd.bed WHERE id = ?)",
            stay().bed()));
        refused("an occupied ward cannot be deactivated", () -> jdbc.update(
            "UPDATE ipd.ward SET active = false WHERE id = (SELECT r.ward_id FROM ipd.room r "
                + "JOIN ipd.bed b ON b.room_id = r.id WHERE b.id = ?)", stay().bed()));
    }
}
