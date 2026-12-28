package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.settings.SettingKeys;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** AHMS-123: the admin makes a one-time link, the person sets a password with it. */
class PasswordResetIT extends AuthItSupport {

    private static final String ADMIN = "user.manage:F";

    private static String linkPath(long userId) {
        return "/api/v1/admin/users/" + userId + "/password-reset";
    }

    private HttpResponse<String> createLink(long userId, String grants) throws Exception {
        return send("POST", linkPath(userId), null, "X-Test-User", "admin-1", "X-Test-Grants", grants);
    }

    private String link(Account account) throws Exception {
        HttpResponse<String> response = createLink(account.id(), ADMIN);
        assertThat(response.statusCode()).isEqualTo(201);
        return json(response).get("token").asString();
    }

    private HttpResponse<String> complete(String token, String password) throws Exception {
        return post(RESET, Map.of("token", token, "newPassword", password));
    }

    private static void assertRefused(HttpResponse<String> response, String field, String messageKey) {
        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode error = json(response).get("fieldErrors").get(0);
        assertThat(error.get("field").asString()).isEqualTo(field);
        assertThat(error.get("messageKey").asString()).isEqualTo(messageKey);
    }

    @Test
    void theLinkIsReturnedOnceAndOnlyItsHashIsStored() throws Exception {
        clock.freeze();
        Account account = newAccount();
        HttpResponse<String> response = createLink(account.id(), ADMIN);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        String token = json(response).get("token").asString();
        assertThat(token).hasSize(43);
        assertThat(Instant.parse(json(response).get("expiresAt").asString()))
            .isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));
        Map<String, Object> row = jdbc.queryForMap("SELECT token_hash, created_by FROM core.password_reset "
            + "WHERE user_id = ?", account.id());
        assertThat((String) row.get("token_hash")).hasSize(64).doesNotContain(token);
        assertThat(row).containsEntry("created_by", "admin-1");
        assertThat(auditRows(account.id())).singleElement().satisfies(audit ->
            assertThat(audit).containsEntry("action", "PASSWORD_RESET_LINK_CREATED").containsEntry("user_id", "admin-1"));
    }

    @Test
    void makingALinkNeedsUserManage() throws Exception {
        Account account = newAccount();
        assertThat(send("POST", linkPath(account.id()), null).statusCode()).isEqualTo(401);
        assertThat(createLink(account.id(), "role.manage:F").statusCode()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.password_reset WHERE user_id = ?", Integer.class,
            account.id())).isZero();
    }

    /** Otherwise a holder of user.manage alone could take over an administrator's account. */
    @Test
    void aLinkForSomeoneWhoManagesRolesNeedsRoleManageToo() throws Exception {
        Account admin = newAccount("ADMIN");
        assertThat(createLink(admin.id(), ADMIN).statusCode()).isEqualTo(403);
        setStatus(admin.id(), "LOCKED");
        assertThat(createLink(admin.id(), ADMIN).statusCode()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.password_reset WHERE user_id = ?", Integer.class,
            admin.id())).isZero();
        assertThat(createLink(admin.id(), ADMIN + ",role.manage:F").statusCode()).isEqualTo(201);
    }

    /** The admin sees the token, so the audit trail must show who could have used it. */
    @Test
    void theResetAuditRowNamesWhoMadeTheLink() throws Exception {
        Account account = newAccount();
        assertThat(complete(link(account), newPassword()).statusCode()).isEqualTo(204);
        assertThat(auditRows(account.id())).filteredOn(row -> "PASSWORD_RESET".equals(row.get("action")))
            .singleElement().satisfies(row -> assertThat(json((String) row.get("details")).get("linkCreatedBy")
                .asString()).isEqualTo("admin-1"));
    }

    @Test
    void unknownAndDisabledUsersGetNoLink() throws Exception {
        assertThat(createLink(999_999_999L, ADMIN).statusCode()).isEqualTo(404);
        Account disabled = newAccount();
        setStatus(disabled.id(), "DISABLED");
        assertThat(createLink(disabled.id(), ADMIN).statusCode()).isEqualTo(409);
        assertThat(actions(disabled.id())).isEmpty();
    }

    @Test
    void theLinkSetsANewPasswordOnceAndEndsAllSessions() throws Exception {
        Account account = newAccount();
        JsonNode one = signIn(account);
        JsonNode two = signIn(account);
        String token = link(account);
        String password = "  " + newPassword() + "  ";

        assertThat(complete(token, password).statusCode()).isEqualTo(204);

        assertThat(storedHash(account.id())).startsWith("$argon2id$").doesNotContain(password.strip());
        assertThat(probe(one)).isEqualTo(401);
        assertThat(probe(two)).isEqualTo(401);
        assertThat(refresh(refreshToken(one)).statusCode()).isEqualTo(401);
        assertThat(jdbc.queryForList("SELECT DISTINCT end_reason FROM core.auth_session WHERE user_id = ?",
            String.class, account.id())).containsExactly("PASSWORD_RESET");
        assertThat(login(account.username(), account.password()).statusCode()).isEqualTo(401);
        assertThat(login(account.username(), password.strip()).statusCode()).isEqualTo(401);
        assertThat(login(account.username(), password).statusCode()).isEqualTo(200);
        assertRefused(complete(token, newPassword()), "token", "validation.ResetLinkInvalid");
        assertThat(actions(account.id())).containsOnlyOnce("PASSWORD_RESET");
    }

    @Test
    void theLinkWorksForAUserWhoNeverHadAPassword() throws Exception {
        Account account = newAccount();
        jdbc.update("DELETE FROM core.user_credential WHERE user_id = ?", account.id());
        String password = newPassword();
        assertThat(complete(link(account), password).statusCode()).isEqualTo(204);
        assertThat(login(account.username(), password).statusCode()).isEqualTo(200);
    }

    @Test
    void theLinkUnlocksALockedUser() throws Exception {
        settings.set(SettingKeys.SECURITY_LOCKOUT_ATTEMPTS, "3");
        Account account = newAccount();
        for (int i = 0; i < 3; i++) {
            login(account.username(), "wrong-password");
        }
        String password = newPassword();
        assertThat(complete(link(account), password).statusCode()).isEqualTo(204);
        assertThat(status(account.id())).isEqualTo("ACTIVE");
        assertThat(failedAttempts(account.id())).isZero();
        assertThat(login(account.username(), password).statusCode()).isEqualTo(200);
    }

    @Test
    void aDisabledUserCannotUseAnEarlierLink() throws Exception {
        Account account = newAccount();
        String token = link(account);
        setStatus(account.id(), "DISABLED");
        assertRefused(complete(token, newPassword()), "token", "validation.ResetLinkInvalid");
        assertThat(status(account.id())).isEqualTo("DISABLED");
    }

    @Test
    void aUserDisabledWhileTheNewPasswordIsHashedKeepsTheOldOne() throws Exception {
        Account account = newAccount();
        String token = link(account);
        String before = storedHash(account.id());
        HttpResponse<String> response = changedDuring(account.id(), () -> complete(token, newPassword()),
            () -> setStatus(account.id(), "DISABLED"));
        assertRefused(response, "token", "validation.ResetLinkInvalid");
        assertThat(storedHash(account.id())).isEqualTo(before);
        assertThat(actions(account.id())).doesNotContain("PASSWORD_RESET");
    }

    @Test
    void aNewLinkCancelsTheEarlierOne() throws Exception {
        Account account = newAccount();
        String first = link(account);
        String second = link(account);
        assertRefused(complete(first, newPassword()), "token", "validation.ResetLinkInvalid");
        assertThat(complete(second, newPassword()).statusCode()).isEqualTo(204);
    }

    @Test
    void anExpiredOrUnknownLinkIsRefused() throws Exception {
        clock.freeze();
        Account account = newAccount();
        String token = link(account);
        clock.advance(Duration.ofMinutes(30));
        assertRefused(complete(token, newPassword()), "token", "validation.ResetLinkInvalid");
        assertRefused(complete("unknown", newPassword()), "token", "validation.ResetLinkInvalid");
        assertRefused(complete("", newPassword()), "token", "validation.ResetLinkInvalid");
        assertRefused(post(RESET, Map.of("newPassword", newPassword())), "token", "validation.ResetLinkInvalid");
    }

    @Test
    void aPasswordThatBreaksThePolicyDoesNotUseUpTheLink() throws Exception {
        Account account = newAccount();
        String token = link(account);

        assertRefused(complete(token, "123456789"), "newPassword", "validation.PasswordTooShort");
        // nine characters that are eighteen UTF-16 units
        assertRefused(complete(token, "\uD83D\uDE00".repeat(9)), "newPassword", "validation.PasswordTooShort");
        assertRefused(complete(token, "p".repeat(201)), "newPassword", "validation.Size");
        assertRefused(complete(token, " ".repeat(12)), "newPassword", "validation.NotBlank");
        settings.set(SettingKeys.SECURITY_PASSWORD_MIN_LENGTH, "20");
        assertRefused(complete(token, "p".repeat(19)), "newPassword", "validation.PasswordTooShort");
        settings.close();

        assertThat(complete(token, "අකුරු-අකුරු").statusCode()).isEqualTo(204);
    }

    @Test
    void theSameLinkUsedTwiceAtOnceWorksOnce() throws Exception {
        Account account = newAccount();
        String token = link(account);
        String password = newPassword();
        assertThat(LoginIT.together(2, () -> complete(token, password).statusCode()))
            .containsExactlyInAnyOrder(204, 400);
    }

    @Test
    void twoLinksMadeAtOnceLeaveOneOpen() throws Exception {
        Account account = newAccount();
        assertThat(LoginIT.together(4, () -> createLink(account.id(), ADMIN).statusCode())).containsOnly(201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.password_reset WHERE user_id = ? "
            + "AND used_at IS NULL AND cancelled_at IS NULL", Integer.class, account.id())).isEqualTo(1);
    }

    @Test
    void missingSettingsFailInsteadOfGuessing() throws Exception {
        Account account = newAccount();
        String token = link(account);
        settings.set(SettingKeys.SECURITY_RESET_LINK_VALIDITY, null);
        assertThat(createLink(account.id(), ADMIN).statusCode()).isEqualTo(500);
        settings.set(SettingKeys.SECURITY_PASSWORD_MIN_LENGTH, null);
        assertThat(complete(token, newPassword()).statusCode()).isEqualTo(500);
    }

    @Test
    void theListOfActionsHoldsNoSecrets() throws Exception {
        Account account = newAccount();
        String token = link(account);
        String password = newPassword();
        complete(token, password);
        List<Map<String, Object>> rows = auditRows(account.id());
        assertThat(rows.toString()).doesNotContain(token, password, account.password(), account.username(), "argon2");
    }
}
