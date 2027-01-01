package com.zettab.ahms.ipd;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Synthetic inpatient rows for the schema tests (AHMS-73). */
final class IpdTestData {

    private IpdTestData() {
    }

    static String code() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    static long ward(JdbcTemplate jdbc, String wardType) {
        return jdbc.queryForObject("INSERT INTO ipd.ward (code, name, ward_type) VALUES (?, ?, ?) RETURNING id",
            Long.class, code(), "Ward " + code(), wardType);
    }

    static long room(JdbcTemplate jdbc, long wardId) {
        return jdbc.queryForObject("INSERT INTO ipd.room (ward_id, room_no, air_conditioned) VALUES (?, ?, false) "
            + "RETURNING id", Long.class, wardId, code());
    }

    static long bed(JdbcTemplate jdbc, long roomId) {
        return jdbc.queryForObject("INSERT INTO ipd.bed (room_id, bed_no) VALUES (?, ?) RETURNING id",
            Long.class, roomId, code());
    }

    /** A bed in a new room of a new ward of that kind. */
    static long bedOfKind(JdbcTemplate jdbc, String wardType) {
        return bed(jdbc, room(jdbc, ward(jdbc, wardType)));
    }

    static long patient(JdbcTemplate jdbc) {
        return jdbc.queryForObject("INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, "
            + "preferred_language, patient_type_default) VALUES (?, 'Test', 'M', DATE '1980-01-01', 'EN', 'PAYING') "
            + "RETURNING id", Long.class, code());
    }

    static long doctor(JdbcTemplate jdbc) {
        long user = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) "
            + "VALUES (?, 'Test doctor') RETURNING id", Long.class, code().toLowerCase());
        return jdbc.queryForObject("INSERT INTO opd.doctor_profile (user_id, registration_number) VALUES (?, ?) "
            + "RETURNING id", Long.class, user, code());
    }

    static long admission(JdbcTemplate jdbc, long patientId, long doctorId, String wardType) {
        return jdbc.queryForObject("INSERT INTO ipd.admission (admission_no, patient_id, doctor_id, ward_type, "
            + "admitted_at, created_by) VALUES (?, ?, ?, ?, now(), 'test') RETURNING id",
            Long.class, code(), patientId, doctorId, wardType);
    }

    static long allocate(JdbcTemplate jdbc, long admissionId, long bedId) {
        return jdbc.queryForObject("INSERT INTO ipd.bed_allocation (admission_id, bed_id, during, created_by) "
            + "VALUES (?, ?, tstzrange(clock_timestamp(), NULL), 'test') RETURNING id", Long.class, admissionId, bedId);
    }
}
