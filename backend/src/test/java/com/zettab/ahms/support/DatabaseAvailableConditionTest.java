package com.zettab.ahms.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DatabaseAvailableConditionTest {

    @Test
    void runsWhenADatabaseIsAvailable() {
        assertThat(DatabaseAvailableCondition.decide(true, false, true).isDisabled()).isFalse();
        assertThat(DatabaseAvailableCondition.decide(false, true, true).isDisabled()).isFalse();
    }

    @Test
    void skipsWithAReasonOnADeveloperMachineWithoutADatabase() {
        var result = DatabaseAvailableCondition.decide(false, false, false);
        assertThat(result.isDisabled()).isTrue();
        assertThat(result.getReason()).get().asString().contains("AHMS_TEST_DB_URL");
    }

    @Test
    void failsInsteadOfSkippingOnCi() {
        assertThatThrownBy(() -> DatabaseAvailableCondition.decide(false, false, true))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("AHMS_TEST_DB_URL");
    }
}
