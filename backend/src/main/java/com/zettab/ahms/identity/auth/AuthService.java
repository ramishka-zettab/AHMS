package com.zettab.ahms.identity.auth;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PrincipalLoader;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sign-in, sessions and sign-out (AHMS-123). A refusal is thrown only after the transaction has committed, so the
 * failure count, the lock, the revocation and their audit rows stay. Every transaction locks in the order user or
 * session row, then other rows, then the audit log.
 */
@Service
public class AuthService {

    static final String LOGIN_SUCCEEDED = "LOGIN_SUCCEEDED";
    static final String LOGIN_FAILED = "LOGIN_FAILED";
    static final String USER_LOCKED = "USER_LOCKED";
    static final String LOGOUT = "LOGOUT";
    static final String SESSION_REVOKED = "SESSION_REVOKED";
    static final String PASSWORD_CHANGED = "PASSWORD_CHANGED";
    static final String PASSWORD_CHANGE_FAILED = "PASSWORD_CHANGE_FAILED";
    static final String ENTITY = "user";
    private static final String UNKNOWN_USER = "unknown";
    private static final String ACTIVE = "ACTIVE";
    /** Values of core.auth_session.lock_state. */
    private static final String LOCKED = "LOCKED";
    private static final String DISPLAY = "DISPLAY";
    /** An ordinary request writes last_seen_at only when it is this fraction of the idle timeout old. */
    private static final int LAST_SEEN_FRACTION = 10;

    /** A fixed piece of SQL, never built from input. */
    private static final String SESSION_OF_USED_TOKEN =
        "id = (SELECT session_id FROM core.auth_used_refresh_token WHERE token_hash = ?)";

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final PrincipalLoader principals;
    private final PasswordHasher hasher;
    private final AccessTokens accessTokens;
    private final SignInSettings settings;
    private final Clock clock;
    private final TransactionTemplate tx;

    AuthService(JdbcTemplate jdbc, AuditService audit, PrincipalLoader principals, PasswordHasher hasher,
            AccessTokens accessTokens, SignInSettings settings, Clock clock, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.principals = principals;
        this.hasher = hasher;
        this.accessTokens = accessTokens;
        this.settings = settings;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    SessionResponse login(String username, String password, String ip) {
        if (PasswordRules.tooLong(password)) {
            throw new InvalidInputException(List.of(FieldIssue.of("password", "Size")));
        }
        Account account = find(username.strip()).orElse(null);
        boolean usable = account != null && ACTIVE.equals(account.status()) && account.passwordHash() != null;
        boolean matches = hasher.matches(password, usable ? account.passwordHash() : null);
        SessionResponse session = tx.execute(status -> {
            if (account == null) {
                audit.record(new AuditEvent(UNKNOWN_USER, null, ip, LOGIN_FAILED, ENTITY, null, null, null,
                    Map.of("reason", "UNKNOWN_USER")));
                return null;
            }
            return matches ? start(account, ip) : fail(account, ip);
        });
        if (session == null) {
            throw new SignInFailedException();
        }
        return session;
    }

    /**
     * The signed-in user's own password (AHMS-258). Keeps {@code session} and ends their others, and cancels open
     * reset links. A wrong current password counts towards the lockout, as a wrong sign-in does.
     *
     * @param session the caller's session, or null to end every session
     */
    void changePassword(long userId, UUID session, String current, String next, String ip) {
        if (PasswordRules.tooLong(current)) {
            throw new InvalidInputException(List.of(FieldIssue.of("currentPassword", "Size")));
        }
        if (PasswordRules.tooLong(next)) {
            throw new InvalidInputException(List.of(FieldIssue.of("newPassword", "Size")));
        }
        if (PasswordRules.tooShort(next, settings.passwordMinLength())) {
            throw new InvalidInputException(List.of(FieldIssue.of("newPassword", "PasswordTooShort")));
        }
        String stored = currentHash(userId);
        boolean matches = hasher.matches(current, stored);
        String replacement = matches ? hasher.hash(next) : null;
        boolean changed = tx.execute(status -> {
            // Checked again under the row lock: a reset or lock may have happened while hashing.
            if (!ACTIVE.equals(lockUser(userId)) || !Objects.equals(stored, currentHash(userId))) {
                return false;
            }
            if (!matches) {
                countWrongPassword(userId, ip, PASSWORD_CHANGE_FAILED);
                return false;
            }
            jdbc.update("UPDATE core.user_credential SET password_hash = ?, password_changed_at = ?, "
                + "failed_attempts = 0 WHERE user_id = ?", replacement, now(), userId);
            jdbc.update("UPDATE core.password_reset SET cancelled_at = ? WHERE user_id = ? AND used_at IS NULL "
                + "AND cancelled_at IS NULL", now(), userId);
            int ended = jdbc.update("UPDATE core.auth_session SET ended_at = ?, end_reason = 'PASSWORD_CHANGED' "
                + "WHERE user_id = ? AND ended_at IS NULL AND id IS DISTINCT FROM ?", now(), userId, session);
            record(String.valueOf(userId), ip, PASSWORD_CHANGED, userId,
                Map.of("sessionsEnded", String.valueOf(ended)));
            return true;
        });
        if (!changed) {
            throw new InvalidInputException(List.of(FieldIssue.of("currentPassword", "CurrentPasswordWrong")));
        }
    }

    SessionResponse refresh(String refreshToken, String ip) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new SignInFailedException();
        }
        String hash = SecretTokens.hash(refreshToken);
        SessionResponse session = tx.execute(status -> rotate(hash, ip));
        if (session == null) {
            throw new SignInFailedException();
        }
        return session;
    }

    /** Ends the token's session; also for a token that was just replaced. An unknown token changes nothing. */
    void logout(String refreshToken, String ip) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return;
        }
        String hash = SecretTokens.hash(refreshToken);
        tx.executeWithoutResult(status -> {
            if (!end("refresh_hash = ?", hash, "LOGOUT", ip, LOGOUT)) {
                // Replaced already, perhaps by a refresh running at this moment: still the same session.
                end(SESSION_OF_USED_TOKEN, hash, "LOGOUT", ip, LOGOUT);
            }
        });
    }

    /**
     * Locks the token's session (AHMS-257), also for a token that was just replaced. A lock is never changed or
     * lifted: the password signs in again and makes a new session.
     */
    void lock(String refreshToken, boolean waitingRoom) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return;
        }
        String hash = SecretTokens.hash(refreshToken);
        String state = waitingRoom ? DISPLAY : LOCKED;
        tx.executeWithoutResult(status -> {
            if (!lockWhere("refresh_hash = ?", state, hash)) {
                lockWhere(SESSION_OF_USED_TOKEN, state, hash);
            }
        });
    }

    /**
     * The principal of a request whose access token names this session, or empty when it no longer counts. A locked
     * session counts for nothing; a waiting-room session only for reading the waiting-room screen.
     */
    Optional<AhmsPrincipal> principalFor(long userId, UUID sessionId, boolean waitingRoomRead) {
        List<Instant> seen = jdbc.query("SELECT last_seen_at FROM core.auth_session WHERE id = ? AND user_id = ? "
                + "AND ended_at IS NULL AND created_at >= ? AND (lock_state IS NULL OR (lock_state = ? AND ?))",
            (rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant(), sessionId, userId,
            at(clock.instant().minus(settings.sessionMaxLength())), DISPLAY, waitingRoomRead);
        if (seen.isEmpty()) {
            return Optional.empty();
        }
        Duration idle = settings.idleTimeout();
        Instant now = clock.instant();
        Instant cutoff = now.minus(idle);
        if (seen.get(0).isBefore(cutoff)) {
            return Optional.empty();
        }
        Optional<AhmsPrincipal> principal = principals.load(userId);
        if (principal.isPresent() && seen.get(0).isBefore(now.minus(idle.dividedBy(LAST_SEEN_FRACTION)))) {
            // The conditions are repeated, so a session that ended or went stale meanwhile is not brought back.
            jdbc.update("UPDATE core.auth_session SET last_seen_at = ? WHERE id = ? AND ended_at IS NULL "
                + "AND last_seen_at >= ?", at(now), sessionId, at(cutoff));
        }
        return principal;
    }

    private Optional<Account> find(String username) {
        // PostgreSQL text cannot hold a null character, so no such user exists.
        if (username.indexOf('\0') >= 0) {
            return Optional.empty();
        }
        return jdbc.query("SELECT u.id, u.status, c.password_hash FROM core.app_user u "
                + "LEFT JOIN core.user_credential c ON c.user_id = u.id WHERE lower(u.username) = lower(?)",
            (rs, i) -> new Account(rs.getLong("id"), rs.getString("status"), rs.getString("password_hash")),
            username).stream().findFirst();
    }

    /** Inside a transaction, after the password matched: the account is checked again under its row lock. */
    private SessionResponse start(Account account, String ip) {
        String status = lockUser(account.id());
        // A reset or lock may have happened while the password was being hashed.
        if (!ACTIVE.equals(status) || !Objects.equals(account.passwordHash(), currentHash(account.id()))) {
            failed(account.id(), ip, "CHANGED_DURING_SIGN_IN");
            return null;
        }
        jdbc.update("UPDATE core.user_credential SET failed_attempts = 0 WHERE user_id = ?", account.id());
        jdbc.update("UPDATE core.app_user SET last_sign_in_at = ? WHERE id = ?", now(), account.id());
        UUID sessionId = UUID.randomUUID();
        String refreshToken = SecretTokens.create();
        jdbc.update("INSERT INTO core.auth_session (id, user_id, refresh_hash, created_at, last_seen_at) "
            + "VALUES (?, ?, ?, ?, ?)", sessionId, account.id(), SecretTokens.hash(refreshToken), now(), now());
        SessionResponse session = session(account.id(), sessionId, refreshToken, null, clock.instant());
        if (session == null) {
            throw new SignInFailedException();   // no longer active: roll the new session back
        }
        Map<String, String> details = new HashMap<>();
        details.put("session", sessionId.toString());
        if (session.user().mfaRequired()) {
            details.put("mfa", "REQUIRED_NOT_SET_UP");
        }
        record(String.valueOf(account.id()), ip, LOGIN_SUCCEEDED, account.id(), details);
        return session;
    }

    /** Inside a transaction: counts the wrong password and locks the account when the setting says so. */
    private SessionResponse fail(Account account, String ip) {
        String status = lockUser(account.id());
        // Only a password that was really checked, on an account that is still active, is counted.
        if (!ACTIVE.equals(status) || !ACTIVE.equals(account.status()) || account.passwordHash() == null) {
            String reason = !ACTIVE.equals(status) ? status
                : !ACTIVE.equals(account.status()) ? account.status() : "NO_PASSWORD";
            failed(account.id(), ip, reason);
            return null;
        }
        countWrongPassword(account.id(), ip, LOGIN_FAILED);
        return null;
    }

    /** Inside a transaction, with the user's row locked: counts it and locks the account when the setting says so. */
    private void countWrongPassword(long userId, String ip, String action) {
        List<Integer> attempts = jdbc.queryForList("UPDATE core.user_credential SET failed_attempts = "
            + "failed_attempts + 1 WHERE user_id = ? RETURNING failed_attempts", Integer.class, userId);
        boolean lock = !attempts.isEmpty()
            && settings.lockoutAttempts().filter(limit -> attempts.get(0) >= limit).isPresent();
        if (lock) {
            jdbc.update("UPDATE core.app_user SET status = 'LOCKED' WHERE id = ?", userId);
        }
        record(String.valueOf(userId), ip, action, userId, Map.of("reason", "WRONG_PASSWORD"));
        if (lock) {
            record(String.valueOf(userId), ip, USER_LOCKED, userId,
                Map.of("failedAttempts", String.valueOf(attempts.get(0))));
        }
    }

    /** Inside a transaction. Null means refused; a revocation made here is kept. */
    private SessionResponse rotate(String hash, String ip) {
        // Locked: of two refreshes at once the second waits, then no longer finds the hash.
        List<Current> found = jdbc.query("SELECT id, user_id, created_at, last_seen_at, lock_state, "
                + "ended_at IS NOT NULL AS ended FROM core.auth_session WHERE refresh_hash = ? FOR UPDATE",
            (rs, i) -> new Current(rs.getObject("id", UUID.class), rs.getLong("user_id"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("last_seen_at", OffsetDateTime.class).toInstant(), rs.getString("lock_state"),
                rs.getBoolean("ended")), hash);
        if (found.isEmpty()) {
            end(SESSION_OF_USED_TOKEN, hash, "TOKEN_REUSE", ip, SESSION_REVOKED);
            return null;
        }
        Current current = found.get(0);
        if (current.ended() || current.lastSeenAt().isBefore(clock.instant().minus(settings.idleTimeout()))
                || current.createdAt().isBefore(clock.instant().minus(settings.sessionMaxLength()))) {
            return null;
        }
        String next = SecretTokens.create();
        SessionResponse session = session(current.userId(), current.sessionId(), next, current.lockState(),
            current.createdAt());
        if (session == null) {
            return null;
        }
        jdbc.update("INSERT INTO core.auth_used_refresh_token (token_hash, session_id, used_at) VALUES (?, ?, ?)",
            hash, current.sessionId(), now());
        // Renewing a locked session is no contact: it times out as if nobody had asked.
        OffsetDateTime seen = LOCKED.equals(current.lockState()) ? at(current.lastSeenAt()) : now();
        jdbc.update("UPDATE core.auth_session SET refresh_hash = ?, last_seen_at = ? WHERE id = ?",
            SecretTokens.hash(next), seen, current.sessionId());
        return session;
    }

    /** Locks the live, unlocked session matched by the condition. False when the condition matches no live one. */
    private boolean lockWhere(String condition, String state, String hash) {
        return jdbc.update("UPDATE core.auth_session SET lock_state = COALESCE(lock_state, ?) "
            + "WHERE ended_at IS NULL AND " + condition, state, hash) > 0;
    }

    /** Ends the live session matched by the condition, and audits it. False when there is none. */
    private boolean end(String condition, String hash, String reason, String ip, String action) {
        List<Ended> ended = jdbc.query("UPDATE core.auth_session SET ended_at = ?, end_reason = ? "
                + "WHERE ended_at IS NULL AND " + condition + " RETURNING id, user_id",
            (rs, i) -> new Ended(rs.getObject("id", UUID.class), rs.getLong("user_id")), now(), reason, hash);
        ended.forEach(one -> record(String.valueOf(one.userId()), ip, action, one.userId(),
            Map.of("session", one.sessionId().toString())));
        return !ended.isEmpty();
    }

    /** The answer for a live session, or null when the user is no longer active. */
    private SessionResponse session(long userId, UUID sessionId, String refreshToken, String lockState,
            Instant signedInAt) {
        AhmsPrincipal principal = principals.load(userId).orElse(null);
        if (principal == null) {
            return null;
        }
        List<SessionResponse.Role> roles = jdbc.query("SELECT r.code, r.name FROM core.user_role ur "
                + "JOIN core.role r ON r.id = ur.role_id WHERE ur.user_id = ? ORDER BY r.code",
            (rs, i) -> new SessionResponse.Role(rs.getString("code"), rs.getString("name")), userId);
        List<String> permissions = principal.grants().keySet().stream().sorted().toList();
        List<String> limited = permissions.stream().filter(principal::isLimited).toList();
        long idleSeconds = settings.idleTimeout().toSeconds();
        long secondsLeft = Duration.between(clock.instant(), signedInAt.plus(settings.sessionMaxLength())).toSeconds();
        String accessToken = accessTokens.issue(userId, sessionId, settings.accessTokenLifetime());
        return jdbc.queryForObject("SELECT username, display_name, mfa_enabled FROM core.app_user WHERE id = ?",
            (rs, i) -> {
                boolean mfaRequired = !rs.getBoolean("mfa_enabled")
                    && settings.mfaApplies(roles.stream().map(SessionResponse.Role::code).collect(Collectors.toSet()));
                return new SessionResponse(accessToken, refreshToken, new SessionResponse.User(
                    String.valueOf(userId), rs.getString("username"), rs.getString("display_name"), roles,
                    permissions, limited, idleSeconds, mfaRequired), lockState, Math.max(0, secondsLeft));
            }, userId);
    }

    /** The user's status, with the row locked until the transaction ends. */
    private String lockUser(long userId) {
        return jdbc.query("SELECT status FROM core.app_user WHERE id = ? FOR NO KEY UPDATE",
            rs -> rs.next() ? rs.getString(1) : null, userId);
    }

    private String currentHash(long userId) {
        return jdbc.query("SELECT password_hash FROM core.user_credential WHERE user_id = ?",
            rs -> rs.next() ? rs.getString(1) : null, userId);
    }

    private void failed(long userId, String ip, String reason) {
        record(String.valueOf(userId), ip, LOGIN_FAILED, userId, Map.of("reason", String.valueOf(reason)));
    }

    private void record(String actor, String ip, String action, long userId, Map<String, String> details) {
        audit.record(new AuditEvent(actor, null, ip, action, ENTITY, String.valueOf(userId), null, null, details));
    }

    private OffsetDateTime now() {
        return at(clock.instant());
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private record Account(long id, String status, String passwordHash) {

        @Override
        public String toString() {
            return "Account[id=" + id + "]";
        }
    }

    private record Current(UUID sessionId, long userId, Instant createdAt, Instant lastSeenAt, String lockState, boolean ended) {
    }

    private record Ended(UUID sessionId, long userId) {
    }
}
