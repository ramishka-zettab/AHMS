package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-46: the database itself keeps one permanent patient record and refuses deletes and bad fixed values. */
class PatientSchemaIT extends PostgresIntegrationTest {

    private static final List<String> TABLES = List.of(
        "patient", "patient_contact", "emergency_contact", "allergy", "consent", "patient_document");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private static String pid() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 19);
    }

    private long user() {
        return jdbc.queryForObject(
            "INSERT INTO core.app_user (username, display_name) VALUES (?, 'Patient test') RETURNING id",
            Long.class, "pt-" + UUID.randomUUID());
    }

    private long patient(String pid) {
        return jdbc.queryForObject(
            "INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, preferred_language, "
                + "patient_type_default) VALUES (?, 'Test', 'MALE', DATE '1990-01-01', 'EN', 'PAYING') RETURNING id",
            Long.class, pid);
    }

    /** Inserts a patient with one extra column set to a (bad) value. */
    private long patientWith(String column, String value) {
        return jdbc.queryForObject(
            "INSERT INTO patient.patient (pid, sex_code, date_of_birth, preferred_language, patient_type_default, "
                + "first_name, " + column + ") VALUES (?, 'MALE', DATE '1990-01-01', 'EN', 'PAYING', 'Test', ?) "
                + "RETURNING id",
            Long.class, pid(), value);
    }

    private long document(long patientId, long userId) {
        return jdbc.queryForObject(
            "INSERT INTO patient.patient_document (patient_id, storage_key, name, content_type, size_bytes, "
                + "uploaded_by) VALUES (?, ?, 'scan.pdf', 'application/pdf', 100, ?) RETURNING id",
            Long.class, patientId, "key/" + UUID.randomUUID(), userId);
    }

    private void consent(long patientId, String type, String signedBy, String guardian) {
        jdbc.update("INSERT INTO patient.consent (patient_id, consent_type, signed_by, guardian_name, signed_at) "
            + "VALUES (?, ?, ?, ?, now())", patientId, type, signedBy, guardian);
    }

    private void rolledBack(Runnable body) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    @Test
    void allSixTablesExist() {
        for (String table : TABLES) {
            assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'patient' AND table_name = ?",
                Integer.class, table)).as(table).isEqualTo(1);
        }
    }

    @Test
    void aFullPatientRecordInserts() {
        long userId = user();
        long id = patient(pid());
        jdbc.update("INSERT INTO patient.patient_contact (patient_id, mobile, city_code) VALUES (?, '0771234567', 'X')",
            id);
        jdbc.update("INSERT INTO patient.emergency_contact (patient_id, name, relationship_code, phone) "
            + "VALUES (?, 'Kin', 'SPOUSE', '0711234567')", id);
        jdbc.update("INSERT INTO patient.allergy (patient_id, substance, recorded_by) VALUES (?, 'Penicillin', ?)",
            id, userId);
        long doc = document(id, userId);
        jdbc.update("INSERT INTO patient.consent (patient_id, consent_type, signed_by, signed_at, document_id) "
            + "VALUES (?, 'PDPA', 'PATIENT', now(), ?)", id, doc);

        assertThat(jdbc.queryForObject("SELECT lock_version FROM patient.patient WHERE id = ?", Long.class, id))
            .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.consent WHERE patient_id = ?", Integer.class, id))
            .isEqualTo(1);
    }

    @Test
    void unicodeNamesAreStoredAsTyped() {
        String sinhala = "සුනිල් පෙරේරා";
        String tamil = "கமலா";
        long id = jdbc.queryForObject(
            "INSERT INTO patient.patient (pid, first_name, last_name, sex_code, date_of_birth, preferred_language, "
                + "patient_type_default) VALUES (?, ?, ?, 'FEMALE', DATE '1980-05-05', 'SI', 'NON_PAYING') RETURNING id",
            Long.class, pid(), sinhala, tamil);

        assertThat(jdbc.queryForObject("SELECT first_name FROM patient.patient WHERE id = ?", String.class, id))
            .isEqualTo(sinhala);
        assertThat(jdbc.queryForObject("SELECT last_name FROM patient.patient WHERE id = ?", String.class, id))
            .isEqualTo(tamil);
    }

    @Test
    void aDuplicatePidIsRejected() {
        String pid = pid();
        patient(pid);

        assertThatThrownBy(() -> patient(pid)).hasMessageContaining("patient_pid_key");
    }

    @Test
    void aPidCannotChange() {
        long id = patient(pid());

        rolledBack(() -> assertThatThrownBy(
            () -> jdbc.update("UPDATE patient.patient SET pid = ? WHERE id = ?", pid(), id))
            .hasMessageContaining("patient.pid is permanent"));
    }

    @Test
    void otherPatientFieldsCanStillChange() {
        long id = patient(pid());

        jdbc.update("UPDATE patient.patient SET first_name = 'Changed', lock_version = lock_version + 1 WHERE id = ?",
            id);

        assertThat(jdbc.queryForObject("SELECT first_name FROM patient.patient WHERE id = ?", String.class, id))
            .isEqualTo("Changed");
    }

    @Test
    void noPatientTableAllowsDeleteOrTruncate() {
        long userId = user();
        long id = patient(pid());
        jdbc.update("INSERT INTO patient.patient_contact (patient_id, mobile) VALUES (?, '0771234567')", id);
        jdbc.update("INSERT INTO patient.emergency_contact (patient_id, name, relationship_code, phone) "
            + "VALUES (?, 'Kin', 'SPOUSE', '0711234567')", id);
        jdbc.update("INSERT INTO patient.allergy (patient_id, substance, recorded_by) VALUES (?, 'Dust', ?)",
            id, userId);
        document(id, userId);
        consent(id, "PHOTO", "PATIENT", null);

        for (String table : TABLES) {
            rolledBack(() -> assertThatThrownBy(() -> jdbc.update("DELETE FROM patient." + table))
                .as("delete " + table).hasMessageContaining("are never deleted"));
            rolledBack(() -> assertThatThrownBy(() -> jdbc.execute("TRUNCATE patient." + table + " CASCADE"))
                .as("truncate " + table).hasMessageContaining("are never deleted"));
        }
    }

    @Test
    void fixedValuesAreChecked() {
        assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, preferred_language, "
                + "patient_type_default) VALUES (?, 'T', 'MALE', DATE '1990-01-01', 'FR', 'PAYING')", pid()))
            .hasMessageContaining("preferred_language");
        assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, preferred_language, "
                + "patient_type_default) VALUES (?, 'T', 'MALE', DATE '1990-01-01', 'EN', 'VIP')", pid()))
            .hasMessageContaining("patient_type_default");
        assertThatThrownBy(() -> patientWith("allergy_status", "MAYBE")).hasMessageContaining("allergy_status");
        assertThatThrownBy(() -> patientWith("status", "GONE")).hasMessageContaining("patient_status");
    }

    @Test
    void allergyStateIsChecked() {
        long userId = user();
        long id = patient(pid());

        assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO patient.allergy (patient_id, substance, state, recorded_by) VALUES (?, 'X', 'DELETED', ?)",
            id, userId)).hasMessageContaining("allergy_state");
    }

    @Test
    void consentTypeAndSignerAreChecked() {
        long id = patient(pid());

        assertThatThrownBy(() -> consent(id, "MARKETING", "PATIENT", null)).hasMessageContaining("consent_type");
        assertThatThrownBy(() -> consent(id, "PDPA", "NEIGHBOUR", null)).hasMessageContaining("consent_signed_by");
    }

    @Test
    void aGuardianOrNextOfKinConsentNeedsTheirName() {
        long id = patient(pid());

        assertThatThrownBy(() -> consent(id, "PDPA", "GUARDIAN", null)).hasMessageContaining("consent_signer_name");
        assertThatThrownBy(() -> consent(id, "PDPA", "NEXT_OF_KIN", "  ")).hasMessageContaining("consent_signer_name");
        consent(id, "PDPA", "GUARDIAN", "Parent Name");
        consent(id, "PHOTO", "PATIENT", null);
    }

    @Test
    void aMobileNumberHoldsDigitsOnly() {
        long id = patient(pid());

        assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO patient.patient_contact (patient_id, mobile) VALUES (?, '077-123 4567')", id))
            .hasMessageContaining("patient_contact_mobile_digits");
    }

    @Test
    void aPatientHasOneContactRow() {
        long id = patient(pid());
        jdbc.update("INSERT INTO patient.patient_contact (patient_id, mobile) VALUES (?, '0771234567')", id);

        assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO patient.patient_contact (patient_id, mobile) VALUES (?, '0771234568')", id))
            .hasMessageContaining("patient_contact_patient_id_key");
    }

    @Test
    void blankNamesAreRejected() {
        assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, preferred_language, "
                + "patient_type_default) VALUES (?, '   ', 'MALE', DATE '1990-01-01', 'EN', 'PAYING')", pid()))
            .hasMessageContaining("patient_first_name");
        assertThatThrownBy(() -> patientWith("last_name", "")).hasMessageContaining("patient_last_name");
    }

    @Test
    void aConsentCannotPointAtAnotherPatientsDocument() {
        long user = user();
        long a = patient(pid());
        long b = patient(pid());
        long docOfB = document(b, user);

        rolledBack(() -> assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO patient.consent (patient_id, consent_type, signed_by, signed_at, document_id) "
                + "VALUES (?, 'PDPA', 'PATIENT', now(), ?)", a, docOfB))
            .hasMessageContaining("consent_document_same_patient"));
        rolledBack(() -> jdbc.update(
            "INSERT INTO patient.consent (patient_id, consent_type, signed_by, signed_at, document_id) "
                + "VALUES (?, 'PDPA', 'PATIENT', now(), ?)", b, docOfB));
    }

    @Test
    void aRecordCannotBeMovedToAnotherPatient() {
        long user = user();
        long a = patient(pid());
        long b = patient(pid());
        for (String table : List.of("patient_contact", "emergency_contact", "allergy", "consent", "patient_document")) {
            jdbc.update("INSERT INTO patient." + table + " (patient_id, " + switch (table) {
                case "patient_contact" -> "mobile) VALUES (?, '0700000000')";
                case "emergency_contact" -> "name, relationship_code, phone) VALUES (?, 'Test', 'SPOUSE', '0700000000')";
                case "allergy" -> "substance, recorded_by) VALUES (?, 'Dust', " + user + ")";
                case "consent" -> "consent_type, signed_by, signed_at) VALUES (?, 'PDPA', 'PATIENT', now())";
                default -> "storage_key, name, content_type, size_bytes, uploaded_by) VALUES (?, 'k/" + UUID.randomUUID()
                    + "', 'scan.pdf', 'application/pdf', 100, " + user + ")";
            }, a);
            rolledBack(() -> assertThatThrownBy(
                () -> jdbc.update("UPDATE patient." + table + " SET patient_id = ? WHERE patient_id = ?", b, a))
                .as(table).hasMessageContaining("cannot move to another patient"));
        }
    }

    @Test
    void aDocumentKeepsItsStorageKey() {
        long id = document(patient(pid()), user());

        rolledBack(() -> assertThatThrownBy(
            () -> jdbc.update("UPDATE patient.patient_document SET storage_key = 'other' WHERE id = ?", id))
            .hasMessageContaining("storage_key is permanent"));
    }

    @Test
    void documentSizeKeyAndRequiredPatientFieldsAreChecked() {
        long user = user();
        long p = patient(pid());
        String key = "key/" + UUID.randomUUID();
        String insert = "INSERT INTO patient.patient_document (patient_id, storage_key, name, content_type, "
            + "size_bytes, uploaded_by) VALUES (?, ?, 'scan.pdf', 'application/pdf', ?, ?)";
        assertThatThrownBy(() -> jdbc.update(insert, p, "key/" + UUID.randomUUID(), 0, user))
            .hasMessageContaining("patient_document_size_positive");
        jdbc.update(insert, p, key, 10, user);
        assertThatThrownBy(() -> jdbc.update(insert, p, key, 10, user)).hasMessageContaining("storage_key");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO patient.patient (pid, first_name, date_of_birth, "
            + "preferred_language, patient_type_default) VALUES (?, 'Test', DATE '1990-01-01', 'EN', 'PAYING')", pid()))
            .hasMessageContaining("sex_code");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO patient.patient (pid, first_name, sex_code, "
            + "preferred_language, patient_type_default) VALUES (?, 'Test', 'MALE', 'EN', 'PAYING')", pid()))
            .hasMessageContaining("date_of_birth");
    }

    @Test
    void aDocumentIsOneOfTheThreeTypesAndHasAName() {
        long user = user();
        long p = patient(pid());
        String insert = "INSERT INTO patient.patient_document (patient_id, storage_key, name, content_type, "
            + "size_bytes, uploaded_by) VALUES (?, ?, ?, ?, 10, ?)";
        assertThatThrownBy(() -> jdbc.update(insert, p, "key/" + UUID.randomUUID(), "a.html", "text/html", user))
            .hasMessageContaining("patient_document_content_type");
        assertThatThrownBy(() -> jdbc.update(insert, p, "key/" + UUID.randomUUID(), "  ", "image/png", user))
            .hasMessageContaining("patient_document_name_not_blank");
    }
}
