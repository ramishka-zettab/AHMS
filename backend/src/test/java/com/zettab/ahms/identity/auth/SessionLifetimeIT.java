package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.settings.SettingKeys;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** AHMS-290: a session ends a fixed time after sign-in, however much it is used. */
class SessionLifetimeIT extends AuthItSupport {

    /** Within the 15 minutes both of idle timeout and of access token life. */
    private static final Duration STEP = Duration.ofMinutes(10);

    /** Renews every {@link #STEP}, as a browser in use does, and returns the latest session. */
    private JsonNode keepInUse(JsonNode session, Duration total) throws Exception {
        for (Duration used = Duration.ZERO; used.compareTo(total) < 0; used = used.plus(STEP)) {
            clock.advance(STEP);
            var renewed = refresh(refreshToken(session));
            assertThat(renewed.statusCode()).isEqualTo(200);
            session = json(renewed);
        }
        return session;
    }

    @Test
    void aSessionInUseStillEndsAtTheMaximumLength() throws Exception {
        clock.freeze();
        settings.set(SettingKeys.SECURITY_SESSION_MAX_LENGTH, "1");
        Account account = newAccount();

        JsonNode session = keepInUse(signIn(account), Duration.ofMinutes(60));
        assertThat(probe(session)).isNotEqualTo(401);

        clock.advance(Duration.ofSeconds(1));
        assertThat(probe(session)).isEqualTo(401);
        assertThat(refresh(refreshToken(session)).statusCode()).isEqualTo(401);
        assertThat(probe(signIn(account))).isNotEqualTo(401);
    }

    @Test
    void theSessionSaysHowLongItHasLeft() throws Exception {
        clock.freeze();
        settings.set(SettingKeys.SECURITY_SESSION_MAX_LENGTH, "1");

        JsonNode session = signIn(newAccount());
        assertThat(session.get("sessionSecondsLeft").asLong()).isEqualTo(3600);

        assertThat(keepInUse(session, Duration.ofMinutes(20)).get("sessionSecondsLeft").asLong()).isEqualTo(2400);
    }

    @Test
    void theDefaultMaximumIsTwelveHours() throws Exception {
        clock.freeze();
        Account account = newAccount();

        JsonNode session = keepInUse(signIn(account), Duration.ofHours(12));

        clock.advance(Duration.ofSeconds(1));
        assertThat(probe(session)).isEqualTo(401);
        assertThat(refresh(refreshToken(session)).statusCode()).isEqualTo(401);
    }
}
