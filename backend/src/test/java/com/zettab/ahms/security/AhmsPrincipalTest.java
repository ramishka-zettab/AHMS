package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AhmsPrincipalTest {

    private final AhmsPrincipal principal = new AhmsPrincipal("7", Map.of("patient.view", true, "pharmacy.dispense", false),
        Map.of("S1", ScopeLevel.VIEW), Set.of("W1"));

    @Test
    void absentKeyIsNotHeldAndNotLimited() {
        assertThat(principal.holds("diagnosis.edit")).isFalse();
        assertThat(principal.isLimited("diagnosis.edit")).isFalse();
        assertThat(principal.holds("patient.view")).isTrue();
        assertThat(principal.isLimited("patient.view")).isTrue();
        assertThat(principal.isLimited("pharmacy.dispense")).isFalse();
    }

    @Test
    void absentLocationIsNone() {
        assertThat(principal.levelAt("S9")).isEqualTo(ScopeLevel.NONE);
        assertThat(principal.levelAt("S1")).isEqualTo(ScopeLevel.VIEW);
    }
}
