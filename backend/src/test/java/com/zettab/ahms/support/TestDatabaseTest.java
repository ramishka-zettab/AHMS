package com.zettab.ahms.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class TestDatabaseTest {

    @Test
    void acceptsADatabaseWhoseNameEndsInTest() {
        assertThat(TestDatabase.requireThrowawayDatabase("jdbc:postgresql://127.0.0.1:5432/ahms_test"))
            .isEqualTo("jdbc:postgresql://127.0.0.1:5432/ahms_test");
        TestDatabase.requireThrowawayDatabase("jdbc:postgresql://localhost/ahms_test?ssl=false");
    }

    @Test
    void refusesAnythingThatLooksLikeRealData() {
        for (String url : new String[] {
                "jdbc:postgresql://127.0.0.1:5432/ahms",
                "jdbc:postgresql://127.0.0.1:5432/postgres",
                "jdbc:postgresql://127.0.0.1:5432/ahms_testing",
                "jdbc:postgresql://127.0.0.1:5432/"}) {
            assertThatThrownBy(() -> TestDatabase.requireThrowawayDatabase(url))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("_test");
        }
    }

    @Test
    void refusesMissingOrBlankCredentials() {
        for (String value : new String[] {null, "", "   "}) {
            assertThatThrownBy(() -> TestDatabase.requireValue("AHMS_TEST_DB_USER", value))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AHMS_TEST_DB_USER");
        }
        assertThat(TestDatabase.requireValue("AHMS_TEST_DB_USER", "ahms_test")).isEqualTo("ahms_test");
    }
}
