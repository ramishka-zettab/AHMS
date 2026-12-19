package com.zettab.ahms.patient.duplicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-56: the database refuses a second flag for a pair, a self-pair, a delete, and a decision with no basis. */
class DuplicateSchemaIT extends PostgresIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private long patient() {
        return jdbc.queryForObject(
            "INSERT INTO patient.patient (pid, first_name, sex_code, date_of_birth, preferred_language, "
                + "patient_type_default) VALUES (?, 'Test', 'MALE', DATE '1990-01-01', 'EN', 'PAYING') RETURNING id",
            Long.class, "D" + UUID.randomUUID().toString().replace("-", "").substring(0, 19));
    }

    private long flag(long patientId, long candidateId) {
        return jdbc.queryForObject(
            "INSERT INTO patient.duplicate_flag (patient_id, candidate_patient_id, score, reasons) "
                + "VALUES (?, ?, 85, ARRAY['SAME_NAME']) RETURNING id", Long.class, patientId, candidateId);
    }

    private void rolledBack(Runnable body) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    @Test
    void theDefaultRulesAreSeeded() {
        assertThat(jdbc.queryForObject("SELECT value FROM patient.duplicate_rule WHERE rule_key = 'SAME_NIC'",
            Integer.class)).isEqualTo(70);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM patient.duplicate_rule", Integer.class))
            .isGreaterThanOrEqualTo(7);
    }

    @Test
    void aNegativeRuleValueIsRefused() {
        assertThatThrownBy(() -> jdbc.update("UPDATE patient.duplicate_rule SET value = -1 WHERE rule_key = 'SAME_DOB'"))
            .hasMessageContaining("duplicate_rule_value_not_negative");
    }

    @Test
    void aNewFlagIsOpenWithNoDecision() {
        long id = flag(patient(), patient());

        assertThat(jdbc.queryForObject("SELECT status FROM patient.duplicate_flag WHERE id = ?", String.class, id))
            .isEqualTo("OPEN");
    }

    @Test
    void aPairGetsOneFlagWhicheverWayRound() {
        long a = patient();
        long b = patient();
        flag(a, b);

        assertThatThrownBy(() -> flag(a, b)).hasMessageContaining("duplicate_flag_pair_key");
        assertThatThrownBy(() -> flag(b, a)).hasMessageContaining("duplicate_flag_pair_key");
    }

    @Test
    void aPatientCannotBeFlaggedAgainstItself() {
        long a = patient();

        assertThatThrownBy(() -> flag(a, a)).hasMessageContaining("duplicate_flag_two_patients");
    }

    @Test
    void aFlagCannotBeDeletedOrTruncated() {
        flag(patient(), patient());

        rolledBack(() -> assertThatThrownBy(() -> jdbc.update("DELETE FROM patient.duplicate_flag"))
            .hasMessageContaining("are never deleted"));
        rolledBack(() -> assertThatThrownBy(() -> jdbc.execute("TRUNCATE patient.duplicate_flag"))
            .hasMessageContaining("are never deleted"));
    }

    @Test
    void confirmedNeedsAPrimaryThatIsOneOfThePair() {
        long a = patient();
        long b = patient();
        long other = patient();
        long id = flag(a, b);
        String confirm = "UPDATE patient.duplicate_flag SET status = 'CONFIRMED', primary_patient_id = ?, "
            + "decided_by = 'u1', decided_at = now() WHERE id = ?";

        assertThatThrownBy(() -> jdbc.update(
            "UPDATE patient.duplicate_flag SET status = 'CONFIRMED', decided_by = 'u1', decided_at = now() "
                + "WHERE id = ?", id)).hasMessageContaining("duplicate_flag_confirmed_has_primary");
        assertThatThrownBy(() -> jdbc.update(confirm, other, id))
            .hasMessageContaining("duplicate_flag_confirmed_has_primary");
        assertThat(jdbc.update(confirm, b, id)).isEqualTo(1);
    }

    @Test
    void notDuplicateNeedsAReason() {
        long id = flag(patient(), patient());

        assertThatThrownBy(() -> jdbc.update(
            "UPDATE patient.duplicate_flag SET status = 'NOT_DUPLICATE', decided_by = 'u1', decided_at = now() "
                + "WHERE id = ?", id)).hasMessageContaining("duplicate_flag_not_duplicate_has_reason");
        assertThatThrownBy(() -> jdbc.update(
            "UPDATE patient.duplicate_flag SET status = 'NOT_DUPLICATE', decision_reason = '  ', decided_by = 'u1', "
                + "decided_at = now() WHERE id = ?", id)).hasMessageContaining("duplicate_flag_not_duplicate_has_reason");
    }

    @Test
    void aDecisionNeedsWhoAndWhen() {
        long id = flag(patient(), patient());

        assertThatThrownBy(() -> jdbc.update(
            "UPDATE patient.duplicate_flag SET status = 'NOT_DUPLICATE', decision_reason = 'Different people' "
                + "WHERE id = ?", id)).hasMessageContaining("duplicate_flag_decided_has_who");
    }

    @Test
    void anOpenFlagCarriesNoDecision() {
        long id = flag(patient(), patient());

        assertThatThrownBy(() -> jdbc.update(
            "UPDATE patient.duplicate_flag SET decision_reason = 'left over' WHERE id = ?", id))
            .hasMessageContaining("duplicate_flag_open_has_no_decision");
    }

    @Test
    void theStatusIsChecked() {
        long id = flag(patient(), patient());

        assertThatThrownBy(() -> jdbc.update(
            "UPDATE patient.duplicate_flag SET status = 'MERGED', decided_by = 'tester', decided_at = now() "
                + "WHERE id = ?", id))
            .hasMessageContaining("duplicate_flag_status");
    }
}
