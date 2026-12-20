package com.zettab.ahms.patient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** AHMS-49: the registration rules are read from patient.registration_rule, and a missing row is an error. */
class RegistrationRulesTest {

    @Test
    void readsBothValues() {
        RegistrationRules rules = RegistrationRules.from(Map.of("PHONE_DIGITS", 10, "ADULT_AGE_YEARS", 18));

        assertThat(rules).isEqualTo(new RegistrationRules(10, 18));
    }

    @Test
    void missingRowIsAConfigurationError() {
        assertThatThrownBy(() -> RegistrationRules.from(Map.of("PHONE_DIGITS", 10)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("ADULT_AGE_YEARS");
    }
}
