package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.settings.SettingKeys;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** AHMS-257: the server knows a session is locked, and the waiting-room screen gets a session that only it can use. */
class SessionLockIT extends AuthItSupport {

    private static final String LOCK = "/api/v1/auth/lock";
    private static final String DISPLAY = "/api/v1/opd/queue/display";
    private static final String BOARD = "/api/v1/opd/queue";

    private int lock(String refreshToken) throws Exception {
        return post(LOCK, Map.of("refreshToken", refreshToken)).statusCode();
    }

    private int lockForWaitingRoom(String refreshToken) throws Exception {
        return send("POST", LOCK, "{\"refreshToken\":\"" + refreshToken + "\",\"waitingRoom\":true}").statusCode();
    }

    private JsonNode refreshed(JsonNode session) throws Exception {
        HttpResponse<String> response = refresh(refreshToken(session));
        assertThat(response.statusCode()).isEqualTo(200);
        return json(response);
    }

    private int callNext(JsonNode session) throws Exception {
        return send("POST", BOARD + "/doctors/1/call-next", "{}", "Authorization",
            "Bearer " + session.get("accessToken").asString()).statusCode();
    }

    @Test
    void aLockedSessionCannotBeUsedAlsoAfterRefresh() throws Exception {
        Account account = newAccount("RECEPTION");
        JsonNode session = signIn(account);
        assertThat(session.get("lock").isNull()).isTrue();

        assertThat(lock(refreshToken(session))).isEqualTo(204);

        assertThat(probe(session)).isEqualTo(401);
        assertThat(getAs(BOARD, session).statusCode()).isEqualTo(401);
        assertThat(getAs(DISPLAY, session).statusCode()).isEqualTo(401);
        JsonNode reloaded = refreshed(session);
        assertThat(reloaded.get("lock").asString()).isEqualTo("LOCKED");
        assertThat(probe(reloaded)).isEqualTo(401);
        assertThat(getAs(BOARD, reloaded).statusCode()).isEqualTo(401);
        assertThat(refreshed(reloaded).get("lock").asString()).isEqualTo("LOCKED");
    }

    @Test
    void thePasswordGivesANewSessionAndSignOutEndsTheLockedOne() throws Exception {
        Account account = newAccount();
        JsonNode locked = signIn(account);
        lock(refreshToken(locked));

        JsonNode unlocked = signIn(account);
        assertThat(unlocked.get("lock").isNull()).isTrue();
        assertThat(probe(unlocked)).isEqualTo(404);
        assertThat(probe(locked)).isEqualTo(401);

        assertThat(post(LOGOUT, Map.of("refreshToken", refreshToken(locked))).statusCode()).isEqualTo(204);
        assertThat(refresh(refreshToken(locked)).statusCode()).isEqualTo(401);
    }

    @Test
    void refreshingALockedSessionDoesNotKeepItAlive() throws Exception {
        clock.freeze();
        settings.set(SettingKeys.SECURITY_ACCESS_TOKEN_LIFETIME, "60");
        Account account = newAccount();
        JsonNode session = signIn(account);
        lock(refreshToken(session));

        clock.advance(Duration.ofMinutes(10));
        session = refreshed(session);
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        assertThat(refresh(refreshToken(session)).statusCode()).isEqualTo(401);
    }

    @Test
    void aWaitingRoomSessionReadsTheDisplayAndNothingElse() throws Exception {
        Account account = newAccount("RECEPTION");
        JsonNode session = signIn(account);

        assertThat(lockForWaitingRoom(refreshToken(session))).isEqualTo(204);

        assertThat(getAs(DISPLAY, session).statusCode()).isEqualTo(200);
        assertThat(getAs(BOARD, session).statusCode()).isEqualTo(401);
        assertThat(callNext(session)).isEqualTo(401);
        assertThat(probe(session)).isEqualTo(401);
        JsonNode reloaded = refreshed(session);
        assertThat(reloaded.get("lock").asString()).isEqualTo("DISPLAY");
        assertThat(getAs(DISPLAY, reloaded).statusCode()).isEqualTo(200);
        assertThat(getAs(BOARD, reloaded).statusCode()).isEqualTo(401);
    }

    @Test
    void theWaitingRoomScreenStaysSignedInWhileItPolls() throws Exception {
        clock.freeze();
        settings.set(SettingKeys.SECURITY_ACCESS_TOKEN_LIFETIME, "3600");
        Account account = newAccount("RECEPTION");
        JsonNode session = signIn(account);
        session = refreshed(session);
        lockForWaitingRoom(refreshToken(session));

        for (int i = 0; i < 3; i++) {
            clock.advance(Duration.ofMinutes(14));
            assertThat(getAs(DISPLAY, session).statusCode()).isEqualTo(200);
        }
        assertThat(refresh(refreshToken(session)).statusCode()).isEqualTo(200);
    }

    @Test
    void aLockIsNeverChanged() throws Exception {
        Account account = newAccount("RECEPTION");
        JsonNode session = signIn(account);
        lock(refreshToken(session));

        assertThat(lockForWaitingRoom(refreshToken(session))).isEqualTo(204);

        assertThat(getAs(DISPLAY, session).statusCode()).isEqualTo(401);
        assertThat(refreshed(session).get("lock").asString()).isEqualTo("LOCKED");
    }

    @Test
    void theDatabaseAcceptsOnlyTheTwoLockStates() throws Exception {
        Account account = newAccount();
        signIn(account);

        assertThatThrownBy(() -> jdbc.update("UPDATE core.auth_session SET lock_state = 'OPEN' WHERE user_id = ?",
            account.id())).hasMessageContaining("auth_session_lock_state");
    }

    @Test
    void aJustReplacedTokenStillLocksItsSession() throws Exception {
        Account account = newAccount();
        JsonNode first = signIn(account);
        JsonNode second = refreshed(first);

        assertThat(lock(refreshToken(first))).isEqualTo(204);

        assertThat(probe(second)).isEqualTo(401);
        assertThat(refreshed(second).get("lock").asString()).isEqualTo("LOCKED");
    }

    @Test
    void anUnknownOrMissingTokenChangesNothing() throws Exception {
        Account account = newAccount();
        JsonNode session = signIn(account);

        assertThat(lock("not-a-token")).isEqualTo(204);
        assertThat(send("POST", LOCK, "{}").statusCode()).isEqualTo(204);

        assertThat(probe(session)).isEqualTo(404);
    }
}
