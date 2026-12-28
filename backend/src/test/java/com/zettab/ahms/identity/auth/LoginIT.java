package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.settings.SettingKeys;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** AHMS-123: sign-in, failed sign-ins, lockout and the MFA hook. */
class LoginIT extends AuthItSupport {

    @Test
    void aRightPasswordStartsASession() throws Exception {
        Account account = newAccount("ADMIN");
        HttpResponse<String> response = login("  " + account.username().toUpperCase() + " ", account.password());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        JsonNode session = json(response);
        assertThat(session.get("accessToken").asString().split("\\.")).hasSize(3);
        assertThat(refreshToken(session)).hasSize(43);
        JsonNode user = session.get("user");
        assertThat(user.get("id").asString()).isEqualTo(String.valueOf(account.id()));
        assertThat(user.get("username").asString()).isEqualTo(account.username());
        assertThat(user.get("displayName").asString()).isEqualTo("Auth Test");
        assertThat(user.get("roles").get(0).get("code").asString()).isEqualTo("ADMIN");
        assertThat(user.get("roles").get(0).get("name").asString()).isEqualTo("Admin");
        List<String> permissions = new ArrayList<>();
        user.get("permissions").forEach(p -> permissions.add(p.asString()));
        assertThat(permissions).contains("user.manage").isSorted();
        assertThat(user.get("idleTimeoutSeconds").asInt()).isEqualTo(900);
        assertThat(user.get("mfaRequired").asBoolean()).isFalse();

        assertThat(jdbc.queryForObject("SELECT last_sign_in_at IS NOT NULL FROM core.app_user WHERE id = ?",
            Boolean.class, account.id())).isTrue();
        assertThat(jdbc.queryForObject("SELECT refresh_hash FROM core.auth_session WHERE user_id = ?", String.class,
            account.id())).hasSize(64).isNotEqualTo(refreshToken(session));
        assertThat(actions(account.id())).containsExactly("LOGIN_SUCCEEDED");
        assertThat(probe(session)).isEqualTo(404);
    }

    @Test
    void everyFailedSignInGetsTheSameAnswer() throws Exception {
        Account active = newAccount();
        Account locked = newAccount();
        setStatus(locked.id(), "LOCKED");
        Account disabled = newAccount();
        setStatus(disabled.id(), "DISABLED");
        Account noPassword = newAccount();
        jdbc.update("DELETE FROM core.user_credential WHERE user_id = ?", noPassword.id());

        List<HttpResponse<String>> refused = List.of(
            login(active.username(), active.password() + "x"),
            login(active.username(), " " + active.password()),
            login("nobody-" + UUID.randomUUID(), active.password()),
            login(locked.username(), locked.password()),
            login(disabled.username(), disabled.password()),
            login(noPassword.username(), noPassword.password()),
            post(LOGIN, Map.of("username", "a\u0000b", "password", "whatever-password")));

        for (HttpResponse<String> response : refused) {
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(json(response).get("code").asString()).isEqualTo("UNAUTHORIZED");
            assertThat(json(response).get("messageKey").asString()).isEqualTo("error.http.401");
            assertThat(json(response).get("fieldErrors").size()).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.auth_session WHERE user_id IN (?, ?, ?, ?)",
            Integer.class, active.id(), locked.id(), disabled.id(), noPassword.id())).isZero();
    }

    @Test
    void blankOrOverlongInputIsRefusedBeforeAnything() throws Exception {
        Account account = newAccount();
        for (Map<String, String> body : List.of(
                Map.of("username", " ", "password", "x"),
                Map.of("username", "u", "password", "  "),
                Map.of("password", "x"),
                Map.of("username", "u".repeat(101), "password", "x"),
                Map.of("username", account.username(), "password", "p".repeat(201)))) {
            assertThat(post(LOGIN, body).statusCode()).as(body.keySet().toString()).isEqualTo(400);
        }
        assertThat(login(account.username(), "p".repeat(200)).statusCode()).isEqualTo(401);
    }

    @Test
    void aFailedSignInIsAuditedAndCountedAlthoughTheRequestIsRefused() throws Exception {
        Account account = newAccount();
        login(account.username(), "wrong-password-1");

        assertThat(failedAttempts(account.id())).isEqualTo(1);
        assertThat(auditRows(account.id())).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("action", "LOGIN_FAILED").containsEntry("user_id", String.valueOf(account.id()));
            assertThat((String) row.get("details")).contains("WRONG_PASSWORD");
        });
    }

    @Test
    void anUnknownUsernameIsAuditedWithoutTheTypedText() throws Exception {
        long before = jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM audit.audit_event", Long.class);
        String typed = "typed-" + UUID.randomUUID();
        login(typed, "whatever-password");

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT action, user_id, entity_id, details::text AS details "
            + "FROM audit.audit_event WHERE id > ?", before);
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("action", "LOGIN_FAILED").containsEntry("user_id", "unknown");
            assertThat(row.get("entity_id")).isNull();
            assertThat(row.toString()).doesNotContain(typed);
        });
    }

    @Test
    void theAccountLocksAfterTheSetNumberOfWrongPasswords() throws Exception {
        settings.set(SettingKeys.SECURITY_LOCKOUT_ATTEMPTS, "3");
        Account account = newAccount();
        for (int i = 0; i < 2; i++) {
            login(account.username(), "wrong-password");
        }
        assertThat(status(account.id())).isEqualTo("ACTIVE");
        login(account.username(), "wrong-password");
        assertThat(status(account.id())).isEqualTo("LOCKED");

        assertThat(login(account.username(), account.password()).statusCode()).isEqualTo(401);
        login(account.username(), "wrong-password");
        assertThat(failedAttempts(account.id())).isEqualTo(3);
        assertThat(actions(account.id())).containsOnlyOnce("USER_LOCKED").containsSequence("LOGIN_FAILED", "USER_LOCKED");
    }

    @Test
    void withNoLockoutSettingNobodyIsLocked() throws Exception {
        settings.set(SettingKeys.SECURITY_LOCKOUT_ATTEMPTS, null);
        Account account = newAccount();
        for (int i = 0; i < 25; i++) {
            login(account.username(), "wrong-password");
        }
        assertThat(status(account.id())).isEqualTo("ACTIVE");
        assertThat(failedAttempts(account.id())).isEqualTo(25);
        assertThat(login(account.username(), account.password()).statusCode()).isEqualTo(200);
    }

    @Test
    void aRightPasswordResetsTheCount() throws Exception {
        settings.set(SettingKeys.SECURITY_LOCKOUT_ATTEMPTS, "3");
        Account account = newAccount();
        login(account.username(), "wrong-password");
        login(account.username(), "wrong-password");
        signIn(account);
        assertThat(failedAttempts(account.id())).isZero();
        login(account.username(), "wrong-password");
        login(account.username(), "wrong-password");
        assertThat(status(account.id())).isEqualTo("ACTIVE");
    }

    @Test
    void wrongPasswordsAtTheSameMomentAreAllCounted() throws Exception {
        settings.set(SettingKeys.SECURITY_LOCKOUT_ATTEMPTS, null);
        Account account = newAccount();
        assertThat(together(8, () -> login(account.username(), "wrong-password").statusCode())).containsOnly(401);
        assertThat(failedAttempts(account.id())).isEqualTo(8);

        settings.set(SettingKeys.SECURITY_LOCKOUT_ATTEMPTS, "3");
        Account locking = newAccount();
        assertThat(together(8, () -> login(locking.username(), "wrong-password").statusCode())).containsOnly(401);
        assertThat(status(locking.id())).isEqualTo("LOCKED");
        assertThat(failedAttempts(locking.id())).isEqualTo(3);
        assertThat(actions(locking.id())).containsOnlyOnce("USER_LOCKED").filteredOn("LOGIN_FAILED"::equals).hasSize(8);
    }

    @Test
    void theMfaPolicyIsReportedAndDoesNotBlockSignIn() throws Exception {
        Account admin = newAccount("ADMIN");
        Account nurse = newAccount("NURSE");
        Account cashier = newAccount("CASHIER");

        settings.set(SettingKeys.SECURITY_MFA, null);
        assertThat(mfaRequired(admin)).isFalse();
        settings.set(SettingKeys.SECURITY_MFA, "OPTIONAL");
        assertThat(mfaRequired(admin)).isFalse();
        settings.set(SettingKeys.SECURITY_MFA, "ADMIN_CASHIER");
        assertThat(mfaRequired(admin)).isTrue();
        assertThat(mfaRequired(cashier)).isTrue();
        assertThat(mfaRequired(nurse)).isFalse();
        settings.set(SettingKeys.SECURITY_MFA, "ALL");
        assertThat(mfaRequired(nurse)).isTrue();
        assertThat((String) auditRows(nurse.id()).getLast().get("details")).contains("REQUIRED_NOT_SET_UP");

        jdbc.update("UPDATE core.app_user SET mfa_enabled = true WHERE id = ?", nurse.id());
        assertThat(mfaRequired(nurse)).isFalse();
        assertThat((String) auditRows(nurse.id()).getLast().get("details")).doesNotContain("mfa");
    }

    @Test
    void aMissingRequiredSettingFailsInsteadOfGuessing() throws Exception {
        Account account = newAccount();
        for (String key : List.of(SettingKeys.SECURITY_IDLE_TIMEOUT, SettingKeys.SECURITY_ACCESS_TOKEN_LIFETIME)) {
            settings.set(key, null);
            assertThat(login(account.username(), account.password()).statusCode()).as(key).isEqualTo(500);
            settings.close();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.auth_session WHERE user_id = ?", Integer.class,
            account.id())).isZero();
    }

    private boolean mfaRequired(Account account) throws Exception {
        return signIn(account).get("user").get("mfaRequired").asBoolean();
    }

    @Test
    void anOldPasswordStillBeingCheckedWhenItIsReplacedStartsNoSession() throws Exception {
        Account account = newAccount();
        String newHash = hasher.hash(newPassword());
        assertRefusedBecauseOf(account, () -> jdbc.update("UPDATE core.user_credential SET password_hash = ? "
            + "WHERE user_id = ?", newHash, account.id()));
    }

    @Test
    void anAccountLockedWhileThePasswordIsCheckedStartsNoSession() throws Exception {
        Account account = newAccount();
        assertRefusedBecauseOf(account, () -> setStatus(account.id(), "LOCKED"));
    }

    private void assertRefusedBecauseOf(Account account, Runnable change) throws Exception {
        HttpResponse<String> response = changedDuring(account.id(),
            () -> login(account.username(), account.password()), change);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.auth_session WHERE user_id = ?", Integer.class,
            account.id())).isZero();
        assertThat(auditRows(account.id())).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("action", "LOGIN_FAILED");
            assertThat((String) row.get("details")).contains("CHANGED_DURING_SIGN_IN");
        });
    }

    interface Call {
        int run() throws Exception;
    }

    /** Runs the same call on several real threads released at once. */
    static List<Integer> together(int threads, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.run();
                }));
            }
            start.countDown();
            List<Integer> results = new ArrayList<>();
            for (Future<Integer> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
