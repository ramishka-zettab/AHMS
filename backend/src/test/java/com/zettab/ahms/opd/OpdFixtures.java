package com.zettab.ahms.opd;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Synthetic patients and doctors for the opd tests. */
final class OpdFixtures {

    private OpdFixtures() {
    }

    static long patient(JdbcTemplate jdbc, String type, String status) {
        return jdbc.queryForObject("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, "
            + "preferred_language, patient_type_default, status) VALUES (?, 'Visit Test', 'F', DATE '1990-01-01', "
            + "'EN', ?, ?) RETURNING id", Long.class, "IT" + UUID.randomUUID().toString().substring(0, 16), type,
            status);
    }

    static long user(JdbcTemplate jdbc) {
        return jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) VALUES (?, 'Test') "
            + "RETURNING id", Long.class, "it-" + UUID.randomUUID());
    }

    static long doctor(JdbcTemplate jdbc, boolean active) {
        return jdbc.queryForObject("INSERT INTO opd.doctor_profile (user_id, registration_number, active) "
            + "VALUES (?, 'IT-REG', ?) RETURNING id", Long.class, user(jdbc), active);
    }
}
