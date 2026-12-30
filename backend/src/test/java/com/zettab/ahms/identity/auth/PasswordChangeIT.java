package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.settings.SettingKeys;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AHMS-258: a signed-in user changes their own password by giving the current one. */
class PasswordChangeIT extends AuthItSupport {

    private static final String CHANGE = "/api/v1/account/password";

    private HttpResponse<String> change(JsonNode session, String current, String next) throws Exception {
        return send("POST", CHANGE, JsonMapper.builder().build()
            .writeValueAsString(Map.of("currentPassword", current, "newPassword", next)),
            "Authorization", "Bearer " + session.get("accessToken").asString());
    }

    private static void assertRefused(HttpResponse<String> response, String field, String messageKey) {
        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode error = json(response).get("fieldErrors").get(0);
        assertThat(error.get("field").asString()).isEqualTo(field);
        assertThat(error.get("messageKey").asString()).isEqualTo(messageKey);
    }

    /** No role at all: changing your own password needs no permission. */
    @Test
    void theNewPasswordReplacesTheOldAndOnlyTheOtherSessionsEnd() throws Exception {
        Account account = newAccount();
        JsonNode other = signIn(account);
        JsonNode mine = signIn(account);
        String next = newPassword();

        assertThat(change(mine, account.password(), next).statusCode()).isEqualTo(204);

        assertThat(probe(mine)).isEqualTo(404);
        assertThat(refresh(refreshToken(mine)).statusCode()).isEqualTo(200);
        assertThat(probe(other)).isEqualTo(401);
        assertThat(refresh(refreshToken(other)).statusCode()).isEqualTo(401);
        assertThat(login(account.username(), account.password()).statusCode()).isEqualTo(401);
        assertThat(login(account.username(), next).statusCode()).isEqualTo(200);
        assertThat(auditRows(account.id())).filteredOn(row -> "PASSWORD_CHANGED".equals(row.get("action")))
            .singleElement().satisfies(row -> {
                assertThat(row).containsEntry("user_id", String.valueOf(account.id()));
                assertThat((String) row.get("details")).contains("\"sessionsEnded\":\"1\"")
                    .doesNotContain(next, account.password());
            });
    }

    @Test
    void anOpenResetLinkStopsWorking() throws Exception {
        Account account = newAccount();
        HttpResponse<String> link = send("POST", "/api/v1/admin/users/" + account.id() + "/password-reset", null,
            "X-Test-User", "admin-1", "X-Test-Grants", "user.manage:F");

        assertThat(change(signIn(account), account.password(), newPassword()).statusCode()).isEqualTo(204);

        assertRefused(post(RESET, Map.of("token", json(link).get("token").asString(), "newPassword", newPassword())),
            "token", "validation.ResetLinkInvalid");
    }

    @Test
    void notSignedInIsRefused() throws Exception {
        assertThat(post(CHANGE, Map.of("currentPassword", "a", "newPassword", newPassword())).statusCode())
            .isEqualTo(401);
    }

    @Test
    void aWrongCurrentPasswordChangesNothingAndIsCounted() throws Exception {
        Account account = newAccount();
        JsonNode other = signIn(account);
        JsonNode mine = signIn(account);
        String hash = storedHash(account.id());

        assertRefused(change(mine, "not-" + account.password(), newPassword()), "currentPassword",
            "validation.CurrentPasswordWrong");

        assertThat(storedHash(account.id())).isEqualTo(hash);
        assertThat(failedAttempts(account.id())).isEqualTo(1);
        assertThat(probe(other)).isEqualTo(404);
        assertThat(actions(account.id())).contains("PASSWORD_CHANGE_FAILED").doesNotContain("PASSWORD_CHANGED");
    }

    /** Otherwise an unattended screen would allow guessing the password without limit. */
    @Test
    void wrongCurrentPasswordsLockTheAccountAsWrongSignInsDo() throws Exception {
        settings.set(SettingKeys.SECURITY_LOCKOUT_ATTEMPTS, "2");
        Account account = newAccount();
        JsonNode mine = signIn(account);

        change(mine, "wrong-one", newPassword());
        change(mine, "wrong-two", newPassword());

        assertThat(status(account.id())).isEqualTo("LOCKED");
        assertThat(probe(mine)).isEqualTo(401);
        assertThat(actions(account.id())).contains("USER_LOCKED");
    }

    @Test
    void theNewPasswordFollowsThePasswordRules() throws Exception {
        Account account = newAccount();
        JsonNode mine = signIn(account);
        String hash = storedHash(account.id());

        assertRefused(change(mine, account.password(), "short"), "newPassword", "validation.PasswordTooShort");
        assertRefused(change(mine, account.password(), "x".repeat(201)), "newPassword", "validation.Size");
        assertRefused(change(mine, account.password(), " "), "newPassword", "validation.NotBlank");
        assertRefused(change(mine, "x".repeat(201), newPassword()), "currentPassword", "validation.Size");

        assertThat(storedHash(account.id())).isEqualTo(hash);
        assertThat(failedAttempts(account.id())).isZero();
    }

    @Test
    void aPasswordResetWhileThisOneWasBeingCheckedWins() throws Exception {
        Account account = newAccount();
        JsonNode mine = signIn(account);
        String theirs = hasher.hash(newPassword());

        HttpResponse<String> response = changedDuring(account.id(),
            () -> change(mine, account.password(), newPassword()),
            () -> jdbc.update("UPDATE core.user_credential SET password_hash = ? WHERE user_id = ?", theirs,
                account.id()));

        assertRefused(response, "currentPassword", "validation.CurrentPasswordWrong");
        assertThat(storedHash(account.id())).isEqualTo(theirs);
    }
}
