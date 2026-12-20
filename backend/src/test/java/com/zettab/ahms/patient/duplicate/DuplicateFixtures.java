package com.zettab.ahms.patient.duplicate;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Test patients that match nobody else in the shared test database: every date of birth, name, mobile and NIC is
 * unique unless a test passes the same value on purpose. A shared date of birth alone reaches the flag threshold.
 */
final class DuplicateFixtures {

    private static final AtomicInteger DAY = new AtomicInteger(ThreadLocalRandom.current().nextInt(0, 60_000));

    private static final int NAME_RANDOM_LETTERS = 12;

    private final JdbcTemplate jdbc;

    DuplicateFixtures(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    static LocalDate uniqueDob() {
        return LocalDate.of(1800, 1, 1).plusDays(DAY.getAndIncrement());
    }

    static String uniqueName() {
        StringBuilder name = new StringBuilder("Zq");
        for (int i = 0; i < NAME_RANDOM_LETTERS; i++) {
            name.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        return name.toString();
    }

    static String uniqueMobile() {
        return "07" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
    }

    static String uniqueNic() {
        return "N" + UUID.randomUUID().toString().replace("-", "").substring(0, 11).toUpperCase();
    }

    /** A patient with a name, birth date, optional mobile and NIC. Returns its id. */
    long patient(String first, String last, LocalDate dob, String mobile, String nic) {
        long id = jdbc.queryForObject(
            "INSERT INTO patient.patient (pid, first_name, last_name, sex_code, date_of_birth, preferred_language, "
                + "patient_type_default, nic) VALUES (?, ?, ?, 'MALE', ?, 'EN', 'PAYING', ?) RETURNING id",
            Long.class, "F" + UUID.randomUUID().toString().replace("-", "").substring(0, 19), first, last,
            java.sql.Date.valueOf(dob), nic);
        if (mobile != null) {
            jdbc.update("INSERT INTO patient.patient_contact (patient_id, mobile, city_code) VALUES (?, ?, 'COLOMBO')",
                id, mobile);
        }
        return id;
    }

    /** A patient that shares nothing with any other. */
    long loner() {
        return patient(uniqueName(), uniqueName(), uniqueDob(), uniqueMobile(), uniqueNic());
    }

    /** A flag straight into the table, for tests of the review side. The pair is two new patients. */
    long openFlag(long patientId, long candidateId) {
        return jdbc.queryForObject(
            "INSERT INTO patient.duplicate_flag (patient_id, candidate_patient_id, score, reasons) "
                + "VALUES (?, ?, 85, ARRAY['SAME_NAME','SAME_DOB']) RETURNING id", Long.class, patientId, candidateId);
    }
}
