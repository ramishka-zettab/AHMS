package com.zettab.ahms.prescription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-121: the constraints and triggers of the dispensing tables and statuses, with synthetic data only. */
class DispensingSchemaIT extends PostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private record Parents(long rx, long item, long lot) {
    }

    private void rolledBack(Runnable body) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    private void refused(String expected, Runnable body) {
        assertThatThrownBy(() -> rolledBack(body)).hasMessageContaining(expected);
    }

    private long lot(long item) {
        return jdbc.queryForObject("INSERT INTO pharmacy.lot (item_id, location_code, lot_no, expiry_date, state, "
            + "source_type, source_id) SELECT ?, code, ?, CURRENT_DATE + 365, 'AVAILABLE', 'TEST', '1' "
            + "FROM pharmacy.stock_location ORDER BY code LIMIT 1 RETURNING id", Long.class, item,
            PrescriptionFixtures.unique());
    }

    /** A checked prescription with two lines of the same medicine and a lot of it. */
    private Parents parents() {
        long patient = PrescriptionFixtures.patient(jdbc);
        long doctor = PrescriptionFixtures.doctor(jdbc, true);
        long visit = PrescriptionFixtures.visit(jdbc, patient, doctor, LocalDate.now());
        long item = PrescriptionFixtures.medicine(jdbc, false);
        long rx = jdbc.queryForObject("INSERT INTO clinical.prescription (entry_key, rx_no, patient_id, visit_id, "
            + "doctor_id, event_at, entered_at, entered_by, checked_at, checked_by) VALUES (?, ?, ?, ?, ?, now(), "
            + "now(), '1', now(), '1') RETURNING id", Long.class, UUID.randomUUID(),
            "IT-" + PrescriptionFixtures.unique(), patient, visit, doctor);
        for (int line = 1; line <= 2; line++) {
            jdbc.update("INSERT INTO clinical.prescription_line (prescription_id, line_no, item_id, dose, route, "
                + "days, qty, unit_code) VALUES (?, ?, ?, '1 g', 'ORAL', 5, 5, 'G')", rx, line, item);
        }
        return new Parents(rx, item, lot(item));
    }

    private long dispensing(long rx) {
        return jdbc.queryForObject("INSERT INTO pharmacy.dispensing (entry_key, prescription_id, event_at, "
            + "dispensed_by) VALUES (?, ?, now(), '1') RETURNING id", Long.class, UUID.randomUUID(), rx);
    }

    private void line(long dispensing, long rx, int lineNo, long lot, String qty) {
        jdbc.update("INSERT INTO pharmacy.dispensing_line (dispensing_id, prescription_id, line_no, lot_id, qty) "
            + "VALUES (?, ?, ?, ?, ?::numeric)", dispensing, rx, lineNo, lot, qty);
    }

    private void set(long rx, String assignment) {
        jdbc.update("UPDATE clinical.prescription SET " + assignment + ", lock_version = lock_version + 1 "
            + "WHERE id = ?", rx);
    }

    private static final String SENT_BACK = "status = 'SENT_BACK', send_back_reason_code = 'OTHER', "
        + "sent_back_at = now(), sent_back_by = '1'";
    private static final String IN_ERROR = "status = 'ENTERED_IN_ERROR', error_reason = 'x', error_at = now(), "
        + "error_by = '1'";

    @Test
    void aDispensingWithLinesIsStoredAndTheStatusMovesOn() {
        rolledBack(() -> {
            Parents p = parents();
            long first = dispensing(p.rx());
            line(first, p.rx(), 1, p.lot(), "2");
            line(first, p.rx(), 1, lot(p.item()), "3");
            set(p.rx(), "status = 'PART_DISPENSED'");
            set(p.rx(), "status = 'PART_DISPENSED'");
            line(dispensing(p.rx()), p.rx(), 2, p.lot(), "5");
            set(p.rx(), "status = 'DISPENSED'");
        });
    }

    @Test
    void onlyTheAllowedStatusChangesAreAccepted() {
        rolledBack(() -> {
            long rx = parents().rx();
            set(rx, SENT_BACK);
            set(rx, IN_ERROR);
        });
        String[][] refusedChanges = {
            {"status = 'DISPENSED'", "status = 'CHECKED'"},
            {"status = 'DISPENSED'", IN_ERROR},
            {"status = 'PART_DISPENSED'", IN_ERROR},
            {"status = 'PART_DISPENSED'", SENT_BACK},
            {SENT_BACK, "status = 'DISPENSED'"},
        };
        for (String[] change : refusedChanges) {
            refused("a saved prescription is never edited", () -> {
                long rx = parents().rx();
                set(rx, change[0]);
                set(rx, change[1]);
            });
        }
        refused("a saved prescription is never edited",
            () -> set(parents().rx(), "status = 'DISPENSED', checked_by = '2'"));
    }

    @Test
    void sendingBackNeedsAReasonAPersonAndATime() {
        refused("prescription_send_back_complete", () -> set(parents().rx(), "status = 'SENT_BACK'"));
        refused("prescription_send_back_complete",
            () -> set(parents().rx(), "status = 'SENT_BACK', send_back_reason_code = 'OTHER'"));
    }

    @Test
    void aPrescriptionThatIsNotWaitingCannotBeDispensed() {
        for (String state : new String[] {IN_ERROR, SENT_BACK, "status = 'DISPENSED'"}) {
            refused("only a waiting prescription is dispensed", () -> {
                long rx = parents().rx();
                set(rx, state);
                dispensing(rx);
            });
        }
    }

    @Test
    void aLineIsDispensedOnceAndOnlyFromItsOwnMedicine() {
        refused("this prescription line was already dispensed", () -> {
            Parents p = parents();
            line(dispensing(p.rx()), p.rx(), 1, p.lot(), "5");
            line(dispensing(p.rx()), p.rx(), 1, p.lot(), "5");
        });
        refused("the lot is not of the prescribed medicine", () -> {
            Parents p = parents();
            line(dispensing(p.rx()), p.rx(), 1, lot(PrescriptionFixtures.medicine(jdbc, false)), "5");
        });
        refused("dispensing_line_dispensing_fk", () -> {
            Parents p = parents();
            Parents other = parents();
            line(dispensing(p.rx()), other.rx(), 1, other.lot(), "5");
        });
        refused("dispensing_line_qty_positive", () -> {
            Parents p = parents();
            line(dispensing(p.rx()), p.rx(), 1, p.lot(), "0");
        });
    }

    @Test
    void aDispensedPrescriptionCannotBeSentBackOrMarkedEnteredInError() {
        for (String state : new String[] {SENT_BACK, IN_ERROR}) {
            refused("a dispensed prescription cannot be sent back or marked entered in error", () -> {
                Parents p = parents();
                line(dispensing(p.rx()), p.rx(), 1, p.lot(), "5");
                set(p.rx(), state);
            });
        }
    }

    @Test
    void noMoreThanPrescribedIsGiven() {
        refused("more than was prescribed", () -> {
            Parents p = parents();
            line(dispensing(p.rx()), p.rx(), 1, p.lot(), "5.001");
        });
        refused("more than was prescribed", () -> {
            Parents p = parents();
            long dispensing = dispensing(p.rx());
            line(dispensing, p.rx(), 1, p.lot(), "3");
            line(dispensing, p.rx(), 1, lot(p.item()), "3");
        });
    }

    @Test
    void aLaterChangeOfTheMedicinesUnitsDoesNotMoveTheLimit() {
        for (String change : new String[] {"DELETE FROM pharmacy.item_unit_conversion WHERE item_id = ? "
            + "AND unit_code = ?", "UPDATE pharmacy.item_unit_conversion SET factor_to_base = 200 WHERE item_id = ? "
            + "AND unit_code = ?"}) {
            refused("more than was prescribed", () -> {
                Parents p = parents();
                String unit = "IT_" + PrescriptionFixtures.unique();
                jdbc.update("INSERT INTO pharmacy.unit (code) VALUES (?)", unit);
                jdbc.update("INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) "
                    + "VALUES (?, ?, 100)", p.item(), unit);
                long rx = jdbc.queryForObject("INSERT INTO clinical.prescription (entry_key, rx_no, patient_id, "
                    + "visit_id, doctor_id, event_at, entered_at, entered_by, checked_at, checked_by) SELECT ?, ?, "
                    + "patient_id, visit_id, doctor_id, now(), now(), '1', now(), '1' FROM clinical.prescription "
                    + "WHERE id = ? RETURNING id", Long.class, UUID.randomUUID(),
                    "IT-" + PrescriptionFixtures.unique(), p.rx());
                jdbc.update("INSERT INTO clinical.prescription_line (prescription_id, line_no, item_id, dose, route, "
                    + "days, qty, unit_code) VALUES (?, 1, ?, '1', 'ORAL', 1, 1, ?)", rx, p.item(), unit);
                jdbc.update(change, p.item(), unit);
                long dispensing = dispensing(rx);
                line(dispensing, rx, 1, p.lot(), "100");
                line(dispensing, rx, 1, lot(p.item()), "0.001");
            });
        }
    }

    @Test
    void theKeysAreUniqueAndALineMustExist() {
        refused("dispensing_entry_key_key", () -> {
            long rx = parents().rx();
            UUID key = UUID.randomUUID();
            for (int i = 0; i < 2; i++) {
                jdbc.update("INSERT INTO pharmacy.dispensing (entry_key, prescription_id, event_at, dispensed_by) "
                    + "VALUES (?, ?, now(), '1')", key, rx);
            }
        });
        refused("dispensing_line_key", () -> {
            Parents p = parents();
            long dispensing = dispensing(p.rx());
            line(dispensing, p.rx(), 1, p.lot(), "1");
            line(dispensing, p.rx(), 1, p.lot(), "1");
        });
        refused("dispensing_line_prescription_line_fk", () -> {
            Parents p = parents();
            line(dispensing(p.rx()), p.rx(), 9, p.lot(), "1");
        });
    }

    @Test
    void aLineCannotBeAddedToAnEarlierDispensing() {
        refused("lines are added only when the dispensing is saved", () -> {
            Parents p = parents();
            long dispensing = jdbc.queryForObject("INSERT INTO pharmacy.dispensing (entry_key, prescription_id, "
                + "event_at, dispensed_by, created_at) VALUES (?, ?, now(), '1', now() - interval '1 second') "
                + "RETURNING id", Long.class, UUID.randomUUID(), p.rx());
            line(dispensing, p.rx(), 1, p.lot(), "1");
        });
    }

    @Test
    void aSecondDispensingWaitsForTheFirst() throws Exception {
        // Committed, so that a second connection sees it; the rows are synthetic and stay in the test database.
        long rx = transactions.execute(status -> parents().rx());
        try (var other = Executors.newSingleThreadExecutor()) {
            Future<?> second = transactions.execute(status -> {
                dispensing(rx);
                Future<?> waiting = other.submit(() -> transactions.executeWithoutResult(inner -> {
                    inner.setRollbackOnly();
                    dispensing(rx);
                }));
                assertThatThrownBy(() -> waiting.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return waiting;
            });
            second.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void theAllergyConfirmationHasAPersonAndATime() {
        refused("dispensing_allergy_complete", () -> jdbc.update("INSERT INTO pharmacy.dispensing (entry_key, "
            + "prescription_id, event_at, dispensed_by, allergy_confirmed_by) VALUES (?, ?, now(), '1', '1')",
            UUID.randomUUID(), parents().rx()));
    }

    @Test
    void aDispensingIsNeverChangedOrDeleted() {
        for (String sql : new String[] {"UPDATE pharmacy.dispensing SET dispensed_by = '2'",
            "DELETE FROM pharmacy.dispensing_line", "UPDATE pharmacy.dispensing_line SET qty = 1",
            "DELETE FROM pharmacy.dispensing", "TRUNCATE pharmacy.dispensing_line",
            "TRUNCATE pharmacy.dispensing CASCADE"}) {
            refused("a dispensing cannot be changed or removed", () -> {
                Parents p = parents();
                line(dispensing(p.rx()), p.rx(), 1, p.lot(), "5");
                jdbc.execute(sql);
            });
        }
    }

    // A foreign key check locks the referenced row as the table's owner, which needs UPDATE. The test user is a
    // superuser and would pass without it, so the owner's grants are read.
    @Test
    void theOwnerKeepsTheRightTheForeignKeysNeed() {
        for (String table : new String[] {"clinical.prescription", "clinical.prescription_line",
            "pharmacy.dispensing", "pharmacy.lot"}) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_class c, "
                + "aclexplode(coalesce(c.relacl, acldefault('r', c.relowner))) a WHERE c.oid = ?::regclass "
                + "AND a.grantee = c.relowner AND a.privilege_type = 'UPDATE'", Long.class, table))
                .as(table).isEqualTo(1);
        }
    }

    @Test
    void theSendBackReasonsAreSeeded() {
        assertThat(jdbc.queryForList("SELECT i.code FROM core.ref_item i JOIN core.ref_list l ON l.id = i.list_id "
            + "WHERE l.list_key = 'prescription_send_back_reason'", String.class)).contains("OTHER");
    }
}
