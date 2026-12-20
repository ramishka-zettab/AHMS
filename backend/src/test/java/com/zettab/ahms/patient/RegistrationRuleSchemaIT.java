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
}
