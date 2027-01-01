package com.zettab.ahms.prescription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-116: the constraints and triggers of the prescription tables, with synthetic data only. */
class PrescriptionSchemaIT extends PostgresIntegrationTest {

    private static final String ENTERED_IN_ERROR = "UPDATE clinical.prescription SET status = 'ENTERED_IN_ERROR', "
        + "error_reason = 'wrong paper', error_at = now(), error_by = '1', lock_version = lock_version + 1 "
        + "WHERE id = ?";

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
        return UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    /** A patient, an open visit, its doctor and a medicine; only inside a rolled-back transaction. */
    private record Parents(long patient, long visit, long doctor, long item) {
    }

    private Parents parents() {
        long user = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Test') "
            + "RETURNING id", Long.class, "it-" + unique());
        long doctor = jdbc.queryForObject("INSERT INTO opd.doctor_profile (user_id, registration_number) "
            + "VALUES (?, 'IT-REG') RETURNING id", Long.class, user);
        long patient = jdbc.queryForObject("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, "
            + "preferred_language, patient_type_default) VALUES (?, 'Rx Test', 'F', DATE '1990-01-01', 'EN', "
            + "'PAYING') RETURNING id", Long.class, "IT" + unique());
        long visit = jdbc.queryForObject("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, "
            + "visit_type, source, created_by) VALUES (?, ?, ?, CURRENT_DATE, 'PAYING', 'WALK_IN', '1') "
            + "RETURNING id", Long.class, "IT" + unique(), patient, doctor);
        String code = "T" + unique();
        long item = jdbc.queryForObject("INSERT INTO pharmacy.item (code, name_en, form_code, rx_only, "
            + "contains_metal, visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
            + "VALUES (?, ?, 'F1', false, false, false, false, 'G', 'G', 'G') RETURNING id", Long.class, code, code);
        jdbc.update("INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) "
            + "VALUES (?, 'G', 1)", item);
        return new Parents(patient, visit, doctor, item);
    }

    private long prescription(Parents p, String paperNo) {
        return prescription(p, paperNo, UUID.randomUUID(), "IT-" + unique());
    }

    private long prescription(Parents p, String paperNo, UUID key, String rxNo) {
        return jdbc.queryForObject("INSERT INTO clinical.prescription (entry_key, rx_no, paper_no, patient_id, "
            + "visit_id, doctor_id, event_at, entered_at, entered_by, checked_at, checked_by) "
            + "VALUES (?, ?, ?, ?, ?, ?, now(), now(), '1', now(), '1') RETURNING id", Long.class, key, rxNo,
            paperNo, p.patient(), p.visit(), p.doctor());
    }

    private static String paper() {
        return "P-" + String.format("%06d", (int) (Math.random() * 1_000_000));
    }

    private void line(long prescription, Parents p, int lineNo, String dose, String when, String route, int days,
            String qty) {
        jdbc.update("INSERT INTO clinical.prescription_line (prescription_id, line_no, item_id, dose, when_code, "
            + "route, days, qty, unit_code) VALUES (?, ?, ?, ?, ?, ?, ?, ?::numeric, 'G')", prescription, lineNo,
            p.item(), dose, when, route, days, qty);
    }

    private void goodLine(long prescription, Parents p) {
        line(prescription, p, 1, "10 g", null, "ORAL", 5, "50");
    }

    private void set(long id, String assignment) {
        jdbc.update("UPDATE clinical.prescription SET " + assignment + " WHERE id = ?", id);
    }

    @Test
    void aCheckedPrescriptionWithLinesIsStored() {
        rolledBack(() -> {
            Parents p = parents();
            long id = prescription(p, paper());
            goodLine(id, p);
            line(id, p, 2, "Apply thinly", "EXTERNAL_ONLY", "EXTERNAL", 3, "1.250");
            assertThat(jdbc.queryForObject("SELECT status FROM clinical.prescription WHERE id = ?", String.class, id))
                .isEqualTo("CHECKED");
        });
    }

    @Test
    void theKeyAndTheNumbersAreUnique() {
        refused("prescription_entry_key_key", () -> {
            Parents p = parents();
            UUID key = UUID.randomUUID();
            prescription(p, null, key, "IT-" + unique());
            prescription(p, null, key, "IT-" + unique());
        });
        refused("prescription_rx_no_key", () -> {
            Parents p = parents();
            String rxNo = "IT-" + unique();
            prescription(p, null, UUID.randomUUID(), rxNo);
            prescription(p, null, UUID.randomUUID(), rxNo);
        });
        refused("prescription_paper_no_key", () -> {
            Parents p = parents();
            prescription(p, "P-999999");
            prescription(p, "P-999999");
        });
    }

    @Test
    void manyPrescriptionsMayHaveNoPaperNumber() {
        rolledBack(() -> {
            Parents p = parents();
            prescription(p, null);
            prescription(p, null);
        });
    }

    @Test
    void thePaperNumberIsStoredNormalised() {
        for (String bad : new String[] {"P-123", "p-000123", "000123", "P-12345", "P-00012A"}) {
            refused("prescription_paper_no_format", () -> prescription(parents(), bad));
        }
    }

    @Test
    void thePaperNumberIsFreeAgainAfterEnteredInError() {
        rolledBack(() -> {
            Parents p = parents();
            long first = prescription(p, "P-999998");
            jdbc.update(ENTERED_IN_ERROR, first);
            prescription(p, "P-999998");
        });
    }

    @Test
    void theStatusAndTheErrorColumnsGoTogether() {
        rolledBack(() -> {
            Parents p = parents();
            jdbc.update(ENTERED_IN_ERROR, prescription(p, null));
        });
        refused("prescription_error_complete", () -> set(prescription(parents(), null), "status = 'ENTERED_IN_ERROR'"));
        refused("prescription_error_complete", () -> set(prescription(parents(), null),
            "status = 'ENTERED_IN_ERROR', error_reason = 'x', error_at = now()"));
        refused("prescription_error_reason_not_blank", () -> set(prescription(parents(), null),
            "status = 'ENTERED_IN_ERROR', error_reason = ' ', error_at = now(), error_by = '1'"));
        refused("prescription_status", () -> {
            Parents p = parents();
            jdbc.update("INSERT INTO clinical.prescription (entry_key, rx_no, patient_id, visit_id, doctor_id, "
                + "status, event_at, entered_at, entered_by, checked_at, checked_by) VALUES (?, ?, ?, ?, ?, "
                + "'DRAFT', now(), now(), '1', now(), '1')", UUID.randomUUID(), "IT-" + unique(), p.patient(),
                p.visit(), p.doctor());
        });
    }

    @Test
    void anUncheckedPrescriptionCannotExist() {
        refused("checked_by", () -> {
            Parents p = parents();
            jdbc.update("INSERT INTO clinical.prescription (entry_key, rx_no, patient_id, visit_id, doctor_id, "
                + "event_at, entered_at, entered_by, checked_at) VALUES (?, ?, ?, ?, ?, now(), now(), '1', now())",
                UUID.randomUUID(), "IT-" + unique(), p.patient(), p.visit(), p.doctor());
        });
    }

    @Test
    void aSavedPrescriptionIsNeverEditedOrDeleted() {
        for (String change : new String[] {"paper_no = 'P-999997'", "doctor_id = doctor_id, rx_no = 'IT-OTHER'",
            "checked_by = '2'", "lock_version = lock_version + 1"}) {
            refused("a saved prescription is never edited", () -> set(prescription(parents(), null), change));
        }
        refused("a saved prescription is never edited", () -> {
            long id = prescription(parents(), null);
            jdbc.update(ENTERED_IN_ERROR, id);
            set(id, "status = 'CHECKED', error_reason = null, error_at = null, error_by = null");
        });
        refused("a saved prescription is never edited", () -> {
            long id = prescription(parents(), null);
            set(id, "status = 'ENTERED_IN_ERROR', error_reason = 'x', error_at = now(), error_by = '1', "
                + "checked_by = '2'");
        });
        refused("prescriptions are never deleted", () -> jdbc.update("DELETE FROM clinical.prescription WHERE id = ?",
            prescription(parents(), null)));
        refused("prescriptions are never deleted",
            () -> jdbc.execute("TRUNCATE clinical.prescription CASCADE"));
    }

    @Test
    void linesCannotBeChangedOrRemoved() {
        for (String sql : new String[] {"UPDATE clinical.prescription_line SET days = 6 WHERE prescription_id = ?",
            "DELETE FROM clinical.prescription_line WHERE prescription_id = ?"}) {
            refused("prescription lines cannot be changed", () -> {
                Parents p = parents();
                long id = prescription(p, null);
                goodLine(id, p);
                jdbc.update(sql, id);
            });
        }
        refused("prescription lines cannot be changed",
            () -> jdbc.execute("TRUNCATE clinical.prescription_line CASCADE"));
    }

    @Test
    void aLineCannotBeAddedAfterItsPrescriptionWasSaved() {
        refused("lines are added only when the prescription is saved", () -> {
            Parents p = parents();
            long id = jdbc.queryForObject("INSERT INTO clinical.prescription (entry_key, rx_no, patient_id, "
                + "visit_id, doctor_id, event_at, entered_at, entered_by, checked_at, checked_by, created_at) "
                + "VALUES (?, ?, ?, ?, ?, now(), now(), '1', now(), '1', now() - interval '1 second') RETURNING id",
                Long.class, UUID.randomUUID(), "IT-" + unique(), p.patient(), p.visit(), p.doctor());
            goodLine(id, p);
        });
    }

    @Test
    void aLineMustBeComplete() {
        refused("prescription_line_dose_not_blank", () -> badLine(" ", null, "ORAL", 5, "1"));
        refused("prescription_line_route", () -> badLine("1", null, "NOSE", 5, "1"));
        refused("prescription_line_external_route", () -> badLine("1", "EXTERNAL_ONLY", "ORAL", 5, "1"));
        refused("prescription_line_days_positive", () -> badLine("1", null, "ORAL", 0, "1"));
        refused("prescription_line_qty_positive", () -> badLine("1", null, "ORAL", 5, "0"));
        refused("prescription_line_qty_positive", () -> badLine("1", null, "ORAL", 5, "NaN"));
        refused("prescription_line_line_no_key", () -> {
            Parents p = parents();
            long id = prescription(p, null);
            goodLine(id, p);
            goodLine(id, p);
        });
    }

    private void badLine(String dose, String when, String route, int days, String qty) {
        Parents p = parents();
        line(prescription(p, null), p, 1, dose, when, route, days, qty);
    }

    @Test
    void theNumberSequenceAndTheReferenceListsAreSeeded() {
        assertThat(jdbc.queryForObject("SELECT format || ' ' || reset FROM core.number_sequence "
            + "WHERE doc_type = 'RX'", String.class)).isEqualTo("RX-{NNNNNN} NEVER");
        assertThat(codes("medicine_frequency")).contains("ONCE_DAILY", "TWICE_DAILY", "THREE_TIMES_DAILY",
            "FOUR_TIMES_DAILY", "AS_NEEDED");
        assertThat(codes("medicine_when")).contains("BEFORE_MEALS", "AFTER_MEALS", "WITH_MEALS", "AT_BEDTIME",
            "EXTERNAL_ONLY");
    }

    private java.util.List<String> codes(String list) {
        return jdbc.queryForList("SELECT i.code FROM core.ref_item i JOIN core.ref_list l ON l.id = i.list_id "
            + "WHERE l.list_key = ?", String.class, list);
    }

    @Test
    void aPhotoRowIsWrittenOnceAndOnlyForAnAllowedType() {
        String photo = "INSERT INTO clinical.prescription_photo (prescription_id, storage_key, content_type, "
            + "size_bytes, uploaded_by) VALUES (?, ?, ?, ?, (SELECT min(id) FROM core.app_user))";
        rolledBack(() -> jdbc.update(photo, prescription(parents(), null), "k-" + unique(), "image/png", 10));
        refused("prescription_photo_content_type",
            () -> jdbc.update(photo, prescription(parents(), null), "k-" + unique(), "text/html", 10));
        refused("prescription_photo_size_positive",
            () -> jdbc.update(photo, prescription(parents(), null), "k-" + unique(), "image/png", 0));
        for (String change : new String[] {"UPDATE clinical.prescription_photo SET size_bytes = 11",
            "DELETE FROM clinical.prescription_photo"}) {
            assertThatThrownBy(() -> rolledBack(() -> {
                jdbc.update(photo, prescription(parents(), null), "k-" + unique(), "image/png", 10);
                jdbc.execute(change);
            })).isNotNull();
        }
    }
}
