package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-49: the registration rules are seeded, and a zero or negative value is refused. */
class RegistrationRuleSchemaIT extends PostgresIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void seededRowsExist() {
        assertThat(jdbc.queryForObject("SELECT value FROM patient.registration_rule WHERE rule_key = 'PHONE_DIGITS'",
            Integer.class)).isEqualTo(10);
        assertThat(jdbc.queryForObject(
            "SELECT value FROM patient.registration_rule WHERE rule_key = 'ADULT_AGE_YEARS'", Integer.class))
            .isEqualTo(18);
    }

    @Test
    void zeroIsRefused() {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO patient.registration_rule (rule_key, value) VALUES ('X_TEST', 0)"))
                .hasMessageContaining("registration_rule_value_positive");
        });
    }

    /** The phone columns are varchar(20), so a longer digit count would make every valid phone fail on insert. */
    @Test
    void phoneDigitsAboveTheColumnLengthIsRefused() {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.update("UPDATE patient.registration_rule SET value = 20 WHERE rule_key = 'PHONE_DIGITS'");
            assertThatThrownBy(() -> jdbc.update(
                "UPDATE patient.registration_rule SET value = 21 WHERE rule_key = 'PHONE_DIGITS'"))
                .hasMessageContaining("registration_rule_phone_digits_max");
        });
    }
}
