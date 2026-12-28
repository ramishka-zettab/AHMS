package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-123: the credential, session and reset tables and their rules. Every change here is rolled back. */
class AuthSchemaIT extends PostgresIntegrationTest {

    private static final String HASH = "a".repeat(64);
    private static final String OTHER_HASH = "b".repeat(64);
    private static final String SESSION = "00000000-0000-0000-0000-000000000001";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private void rejected(String constraint, String... statements) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            long user = jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) "
                + "VALUES (gen_random_uuid()::text, 'Test') RETURNING id", Long.class);
            for (int i = 0; i < statements.length - 1; i++) {
                jdbc.update(statements[i].replace(":user", String.valueOf(user)));
            }
            String bad = statements[statements.length - 1].replace(":user", String.valueOf(user));
            assertThatThrownBy(() -> jdbc.update(bad)).hasMessageContaining(constraint);
        });
    }

    private static String credential(String userId, String hash, int attempts) {
        return "INSERT INTO core.user_credential (user_id, password_hash, password_changed_at, failed_attempts) "
            + "VALUES (" + userId + ", " + hash + ", now(), " + attempts + ")";
    }

    private static String session(String id, String userId, String hash, String endedAt, String reason) {
        return "INSERT INTO core.auth_session (id, user_id, refresh_hash, created_at, last_seen_at, ended_at, "
            + "end_reason) VALUES ('" + id + "', " + userId + ", '" + hash + "', now(), now(), " + endedAt + ", "
            + reason + ")";
    }

    private static String used(String hash, String sessionId) {
        return "INSERT INTO core.auth_used_refresh_token (token_hash, session_id, used_at) VALUES ('" + hash + "', '"
            + sessionId + "', now())";
    }

    private static String reset(String userId, String hash, String createdBy, String expires, String used,
            String cancelled) {
        return "INSERT INTO core.password_reset (user_id, token_hash, created_by, created_at, expires_at, used_at, "
            + "cancelled_at) VALUES (" + userId + ", '" + hash + "', " + createdBy + ", now(), " + expires + ", "
            + used + ", " + cancelled + ")";
    }

    private static final String LATER = "now() + interval '1 hour'";

    @Test
    void aCredentialBelongsToOneExistingUserAndHoldsAHash() {
        rejected("user_credential_pkey", credential(":user", "'h'", 0), credential(":user", "'h'", 0));
        rejected("user_credential_user_id_fkey", credential("-1", "'h'", 0));
        rejected("user_credential_password_hash_not_blank", credential(":user", "'  '", 0));
        rejected("user_credential_failed_attempts", credential(":user", "'h'", -1));
        rejected("password_changed_at", "INSERT INTO core.user_credential (user_id, password_hash) VALUES (:user, 'h')");
    }

    @Test
    void aSessionHasAUniqueHexHashAndEndsWithAReason() {
        String other = "00000000-0000-0000-0000-000000000002";
        rejected("auth_session_pkey", session(SESSION, ":user", HASH, "NULL", "NULL"),
            session(SESSION, ":user", OTHER_HASH, "NULL", "NULL"));
        rejected("auth_session_user_id_fkey", session(SESSION, "-1", HASH, "NULL", "NULL"));
        rejected("auth_session_refresh_hash_key", session(SESSION, ":user", HASH, "NULL", "NULL"),
            session(other, ":user", HASH, "NULL", "NULL"));
        rejected("auth_session_refresh_hash_hex", session(SESSION, ":user", "Z".repeat(64), "NULL", "NULL"));
        rejected("auth_session_end_reason", session(SESSION, ":user", HASH, "now()", "'OTHER'"));
        rejected("auth_session_ended", session(SESSION, ":user", HASH, "now()", "NULL"));
        rejected("auth_session_ended", session(SESSION, ":user", HASH, "NULL", "'LOGOUT'"));
    }

    @Test
    void aUsedRefreshTokenBelongsToASessionAndGoesWithIt() {
        rejected("auth_used_refresh_token_pkey", session(SESSION, ":user", HASH, "NULL", "NULL"),
            used(OTHER_HASH, SESSION), used(OTHER_HASH, SESSION));
        rejected("auth_used_refresh_token_hash_hex", session(SESSION, ":user", HASH, "NULL", "NULL"),
            used("x".repeat(64), SESSION));
        rejected("auth_used_refresh_token_session_id_fkey", used(HASH, SESSION));
    }

    @Test
    void aResetLinkIsHexUniqueExpiresLaterAndOnlyOneIsOpen() {
        rejected("password_reset_user_id_fkey", reset("-1", HASH, "'1'", LATER, "NULL", "NULL"));
        rejected("password_reset_token_hash_key", reset(":user", HASH, "'1'", LATER, "now()", "NULL"),
            reset(":user", HASH, "'1'", LATER, "NULL", "NULL"));
        rejected("password_reset_token_hash_hex", reset(":user", "G".repeat(64), "'1'", LATER, "NULL", "NULL"));
        rejected("created_by", reset(":user", HASH, "NULL", LATER, "NULL", "NULL"));
        rejected("password_reset_expiry", reset(":user", HASH, "'1'", "now()", "NULL", "NULL"));
        rejected("password_reset_one_open_key", reset(":user", HASH, "'1'", LATER, "NULL", "NULL"),
            reset(":user", OTHER_HASH, "'1'", LATER, "NULL", "NULL"));
    }

    @Test
    void usedAndCancelledLinksDoNotCountAsOpen() {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            String user = String.valueOf(jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) "
                + "VALUES (gen_random_uuid()::text, 'Test') RETURNING id", Long.class));
            jdbc.update(reset(user, HASH, "'1'", LATER, "now()", "NULL"));
            jdbc.update(reset(user, OTHER_HASH, "'1'", LATER, "NULL", "now()"));
            jdbc.update(reset(user, "c".repeat(64), "'1'", LATER, "NULL", "NULL"));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM core.password_reset WHERE user_id = " + user,
                Integer.class)).isEqualTo(3);
        });
    }

    /** History must not vanish with its parent (docs/database.md). A user who leaves is disabled, not deleted. */
    @Test
    void aUserOrSessionWithSignInRowsCannotBeDeleted() {
        deleteRefused("core.app_user", user -> List.of(credential(user, "'h'", 0)));
        deleteRefused("core.app_user", user -> List.of(session(SESSION, user, HASH, "NULL", "NULL")));
        deleteRefused("core.app_user", user -> List.of(reset(user, HASH, "'1'", LATER, "NULL", "NULL")));
        deleteRefused("core.auth_session", user -> List.of(session(SESSION, user, HASH, "NULL", "NULL"),
            used(OTHER_HASH, SESSION)));
    }

    private void deleteRefused(String table, Function<String, List<String>> rows) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            String user = String.valueOf(jdbc.queryForObject("INSERT INTO core.app_user (username, display_name) "
                + "VALUES (gen_random_uuid()::text, 'Test') RETURNING id", Long.class));
            rows.apply(user).forEach(jdbc::update);
            String where = table.endsWith("app_user") ? "id = " + user : "user_id = " + user;
            assertThatThrownBy(() -> jdbc.update("DELETE FROM " + table + " WHERE " + where))
                .isInstanceOf(DataIntegrityViolationException.class);
        });
    }
}
