package com.zettab.ahms.prescription;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Synthetic patients, doctors, visits and medicines for the prescription tests. */
final class PrescriptionFixtures {

    private PrescriptionFixtures() {
    }

    static String unique() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    /** A paper number not used by another test: the test database is shared. */
    static String paper(JdbcTemplate jdbc) {
        while (true) {
            String paper = "P-" + String.format("%06d", (int) (Math.random() * 1_000_000));
            if (jdbc.queryForObject("SELECT count(*) FROM clinical.prescription WHERE paper_no = ?", Long.class,
                    paper) == 0) {
                return paper;
            }
        }
    }

    static long user(JdbcTemplate jdbc) {
        return jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Test') "
            + "RETURNING id", Long.class, "it-" + unique());
    }

    static long doctor(JdbcTemplate jdbc, boolean active) {
        return jdbc.queryForObject("INSERT INTO opd.doctor_profile (user_id, registration_number, active) "
            + "VALUES (?, 'IT-REG', ?) RETURNING id", Long.class, user(jdbc), active);
    }

    static long patient(JdbcTemplate jdbc) {
        return jdbc.queryForObject("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, "
            + "preferred_language, patient_type_default) VALUES (?, 'Rx Patient', 'F', DATE '1990-01-01', 'EN', "
            + "'NON_PAYING') RETURNING id", Long.class, "IT" + unique());
    }

    static String pid(JdbcTemplate jdbc, long patient) {
        return jdbc.queryForObject("SELECT pid FROM patient.patient WHERE id = ?", String.class, patient);
    }

    /** A completed visit, so a patient may have several on one day. */
    static long visit(JdbcTemplate jdbc, long patient, long doctor, java.time.LocalDate day) {
        return jdbc.queryForObject("INSERT INTO opd.visit (visit_no, patient_id, doctor_id, visit_date, visit_type, "
            + "status, source, created_by, completed_at, consultation_amount) VALUES (?, ?, ?, ?, 'NON_PAYING', "
            + "'COMPLETED', 'WALK_IN', 'it', now(), 0) RETURNING id", Long.class, "IT" + unique(), patient, doctor,
            day);
    }

    static long medicine(JdbcTemplate jdbc, boolean externalOnly) {
        String code = "T" + unique();
        // One statement, so the deferred unit references are checked with both rows present.
        return jdbc.queryForObject("WITH i AS (INSERT INTO pharmacy.item (code, name_en, form_code, rx_only, "
            + "contains_metal, visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code, "
            + "cost_price, sale_price) VALUES (?, ?, 'F1', false, false, false, ?, 'G', 'G', 'G', 11.11, 22.22) "
            + "RETURNING id), c AS (INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) "
            + "SELECT id, 'G', 1 FROM i) SELECT id FROM i", Long.class, code, "Rx " + code, externalOnly);
    }
}
