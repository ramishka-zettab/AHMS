package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import org.junit.jupiter.api.Test;

/** AHMS-123: the application does not start with a missing or short signing key. */
class AccessTokensTest {

    @Test
    void theSigningKeyNeedsAtLeast32Bytes() {
        assertThatThrownBy(() -> new AccessTokens("Zq9".repeat(10), Clock.systemUTC()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET")
            .hasMessageNotContaining("Zq9");
        assertThatThrownBy(() -> new AccessTokens("", Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> new AccessTokens("k".repeat(32), Clock.systemUTC())).doesNotThrowAnyException();
    }
}
