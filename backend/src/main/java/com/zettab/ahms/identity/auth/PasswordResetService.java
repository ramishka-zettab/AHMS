package com.zettab.ahms.identity.auth;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.UserChanges;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PrincipalLoader;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * One-time password reset links (AHMS-123). Using one sets the password, unlocks a locked account and ends all the
 * user's sessions. The user's row is locked first, as in {@link AuthService}.
 */
@Service
public class PasswordResetService {

    static final String LINK_CREATED = "PASSWORD_RESET_LINK_CREATED";
    static final String PASSWORD_RESET = "PASSWORD_RESET";
    private static final String DISABLED = "DISABLED";
    private static final String ROLE_MANAGE = "role.manage";
    private static final String USER_MANAGE = "user.manage";

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final PasswordHasher hasher;
    private final SignInSettings settings;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final PrincipalLoader principals;

    PasswordResetService(JdbcTemplate jdbc, AuditService audit, PasswordHasher hasher, SignInSettings settings,
            Clock clock, PlatformTransactionManager txManager, PrincipalLoader principals) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.hasher = hasher;
        this.settings = settings;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.principals = principals;
    }

    /**
     * A new link, which cancels the user's earlier one. 404 for an unknown user, 409 for a disabled one. Whoever holds
     * the link can become that user, so a link for someone who manages roles needs {@code role.manage} as well, and
     * without it the creator must hold everything the user holds (403).
     */
    public ResetLinkView createLink(long userId, AhmsPrincipal creator, String ip) {
        return link(userId, creator, ip, true);
    }

    /**
     * The first link of an account the creator has just added. Its roles are ones the creator was allowed to give, so
     * the creator does not have to hold them.
     */
    public ResetLinkView inviteLink(long userId, AhmsPrincipal creator, String ip) {
        return link(userId, creator, ip, false);
    }

    private ResetLinkView link(long userId, AhmsPrincipal creator, String ip, boolean mustCover) {
        String actor = creator.userId();
        String token = SecretTokens.create();
        return tx.execute(status -> {
            // So a change to what the maker or the user may do is either seen here or cancels this link.
            UserChanges.lock(jdbc);
            String userStatus = lockUser(userId);
            if (userStatus == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            boolean roleManagerTarget = managesRoles(userId);
            if (roleManagerTarget && !creator.holds(ROLE_MANAGE)) {
                throw new AccessDeniedException("role.manage is needed for this user");
            }
            if (UserChanges.lostSinceRequestStarted(jdbc, actor, USER_MANAGE)
                    || roleManagerTarget && UserChanges.lostSinceRequestStarted(jdbc, actor, ROLE_MANAGE)) {
                throw new AccessDeniedException("the permission was taken away");
            }
            if (mustCover) {
                UserChanges.requireCovers(jdbc, principals, creator, userId);
            }
            if (DISABLED.equals(userStatus)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            Instant expires = now.plus(settings.resetLinkValidity());
            jdbc.update("UPDATE core.password_reset SET cancelled_at = ? WHERE user_id = ? AND used_at IS NULL "
                + "AND cancelled_at IS NULL", at(now), userId);
            Long id = jdbc.queryForObject("INSERT INTO core.password_reset (user_id, token_hash, created_by, "
                    + "created_at, expires_at) VALUES (?, ?, ?, ?, ?) RETURNING id",
                Long.class, userId, SecretTokens.hash(token), actor, at(now), at(expires));
            record(actor, ip, LINK_CREATED, userId, Map.of("resetId", String.valueOf(id)));
            return new ResetLinkView(token, expires);
        });
    }

    /**
     * Cancels the open links for this user and the ones this user made. For when what they may do changes: a link is
     * only checked against that when it is made.
     */
    public void cancelOpenLinks(long userId) {
        jdbc.update("UPDATE core.password_reset SET cancelled_at = ? WHERE (user_id = ? OR created_by = ?) "
            + "AND used_at IS NULL AND cancelled_at IS NULL", at(clock.instant()), userId, String.valueOf(userId));
    }

    /** Sets the password. A refused password leaves the link usable. */
    void complete(String token, String newPassword, String ip) {
        // The link is checked before any hashing, so an anonymous caller without one cannot make the server work.
        Link link = token == null ? null : find(SecretTokens.hash(token));
        if (link == null) {
            throw invalidLink();
        }
        if (PasswordRules.tooLong(newPassword)) {
            throw new InvalidInputException(List.of(FieldIssue.of("newPassword", "Size")));
        }
        if (PasswordRules.tooShort(newPassword, settings.passwordMinLength())) {
            throw new InvalidInputException(List.of(FieldIssue.of("newPassword", "PasswordTooShort")));
        }
        String hash = hasher.hash(newPassword);
        tx.executeWithoutResult(status -> apply(link, hash, ip));
    }

    private void apply(Link link, String passwordHash, String ip) {
        long userId = link.userId();
        String status = lockUser(userId);
        OffsetDateTime now = at(clock.instant());
        // Everything is checked again: the link may have been used, or the user disabled, while hashing.
        if (status == null || DISABLED.equals(status) || jdbc.update("UPDATE core.password_reset SET used_at = ? "
                + "WHERE id = ? AND used_at IS NULL AND cancelled_at IS NULL AND expires_at > ?",
                now, link.id(), now) != 1) {
            throw invalidLink();
        }
        jdbc.update("INSERT INTO core.user_credential (user_id, password_hash, password_changed_at) VALUES (?, ?, ?) "
            + "ON CONFLICT (user_id) DO UPDATE SET password_hash = EXCLUDED.password_hash, "
            + "password_changed_at = EXCLUDED.password_changed_at, failed_attempts = 0", userId, passwordHash, now);
        int unlocked = jdbc.update("UPDATE core.app_user SET status = 'ACTIVE' WHERE id = ? AND status = 'LOCKED'",
            userId);
        int ended = jdbc.update("UPDATE core.auth_session SET ended_at = ?, end_reason = 'PASSWORD_RESET' "
            + "WHERE user_id = ? AND ended_at IS NULL", now, userId);
        record(String.valueOf(userId), ip, PASSWORD_RESET, userId, Map.of("resetId", String.valueOf(link.id()),
            "linkCreatedBy", link.createdBy(), "unlocked", String.valueOf(unlocked == 1),
            "sessionsEnded", String.valueOf(ended)));
    }

    /** The open, unexpired link of a user who is not disabled, or null. */
    private Link find(String tokenHash) {
        return jdbc.query("SELECT r.id, r.user_id, r.created_by FROM core.password_reset r "
                + "JOIN core.app_user u ON u.id = r.user_id "
                + "WHERE r.token_hash = ? AND r.used_at IS NULL AND r.cancelled_at IS NULL AND r.expires_at > ? "
                + "AND u.status <> 'DISABLED'",
            (rs, i) -> new Link(rs.getLong("id"), rs.getLong("user_id"), rs.getString("created_by")),
            tokenHash, at(clock.instant()))
            .stream().findFirst().orElse(null);
    }

    /** Asked of the roles, not of a principal, because a locked user has none. */
    private boolean managesRoles(long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM core.user_role ur "
            + "JOIN core.role_permission rp ON rp.role_id = ur.role_id "
            + "JOIN core.permission p ON p.id = rp.permission_id "
            + "WHERE ur.user_id = ? AND p.key = ?)", Boolean.class, userId, ROLE_MANAGE));
    }

    private String lockUser(long userId) {
        return jdbc.query("SELECT status FROM core.app_user WHERE id = ? FOR NO KEY UPDATE",
            rs -> rs.next() ? rs.getString(1) : null, userId);
    }

    private void record(String actor, String ip, String action, long userId, Map<String, String> details) {
        audit.record(new AuditEvent(actor, null, ip, action, AuthService.ENTITY, String.valueOf(userId), null, null,
            details));
    }

    private static InvalidInputException invalidLink() {
        return new InvalidInputException(List.of(FieldIssue.of("token", "ResetLinkInvalid")));
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private record Link(long id, long userId, String createdBy) {
    }
}
