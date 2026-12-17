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
}
