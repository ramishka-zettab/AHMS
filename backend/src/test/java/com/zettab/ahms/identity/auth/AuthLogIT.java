package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.settings.SettingKeys;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** AHMS-123: no password, token or typed username reaches the log, the audit log or a request's toString. */
@ExtendWith(OutputCaptureExtension.class)
class AuthLogIT extends AuthItSupport {

    @Test
    void noSecretIsLoggedOrAudited(CapturedOutput output) throws Exception {
        long firstRow = jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM audit.audit_event", Long.class);
        Account account = newAccount();
        String typed = "typed-" + UUID.randomUUID();
        String wrong = newPassword();
        String chosen = newPassword();
        String overlong = "z".repeat(201);

        login(typed, wrong);
        login(account.username(), wrong);
        login(account.username(), overlong);
        login("y".repeat(101), wrong);
        send("POST", LOGIN, "{\"username\":\"" + typed + "\",\"password\":\"" + wrong + "\"");   // broken JSON
        JsonNode session = signIn(account);
        JsonNode renewed = json(refresh(refreshToken(session)));
        refresh(refreshToken(session));
        probe(renewed);
        String token = json(send("POST", "/api/v1/admin/users/" + account.id() + "/password-reset", null,
            "X-Test-User", "admin-1", "X-Test-Grants", "user.manage:F")).get("token").asString();
        post(RESET, Map.of("token", token, "newPassword", "short"));
        post(RESET, Map.of("token", token, "newPassword", chosen));
        post(LOGOUT, Map.of("refreshToken", refreshToken(renewed)));
        settings.set(SettingKeys.SECURITY_IDLE_TIMEOUT, null);
        login(account.username(), chosen);   // the one path that logs an error

        List<String> secrets = List.of(account.password(), wrong, chosen, typed, overlong, "y".repeat(101), token,
            refreshToken(session), refreshToken(renewed), session.get("accessToken").asString(),
            renewed.get("accessToken").asString(), "$argon2");
        assertThat(output.getAll()).doesNotContain(secrets);
        String audit = jdbc.queryForList("SELECT * FROM audit.audit_event WHERE id > ?", firstRow).toString();
        assertThat(audit).doesNotContain(secrets).doesNotContain(account.username());
    }

    @Test
    void recordsThatHoldSecretsDoNotPrintThem() {
        String secret = newPassword();
        assertThat(List.of(
            new LoginRequest(secret, secret),
            new RefreshRequest(secret),
            new ResetPasswordRequest(secret, secret),
            new LockRequest(secret, true),
            new SessionResponse(secret, secret, null, null, 0),
            new ResetLinkView(secret, null)))
            .allSatisfy(record -> assertThat(record.toString()).doesNotContain(secret));
    }
}
