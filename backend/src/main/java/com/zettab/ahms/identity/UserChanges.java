package com.zettab.ahms.identity;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.PrincipalLoader;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/**
 * Changes to users and to what roles grant take turns (AHMS-137): each checks who holds what before it writes. The
 * lock is held until the transaction ends and is taken before any row lock.
 */
public final class UserChanges {

    private static final long LOCK_KEY = 1_370_001L;

    private static final String ROLE_MANAGE = "role.manage";

    private UserChanges() {
    }

    public static void lock(JdbcTemplate jdbc) {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> { }, LOCK_KEY);
    }

    /**
     * Whether the caller's account no longer holds the permission. A request's grants are read before the lock, so
     * what is about to be given is checked again. A caller without an account (test sign-in) has nothing to lose.
     */
    public static boolean lostSinceRequestStarted(JdbcTemplate jdbc, String callerId, String permission) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM core.app_user u "
            + "WHERE u.id::text = ? AND (u.status <> 'ACTIVE' OR NOT EXISTS (SELECT 1 FROM core.user_role ur "
            + "JOIN core.role_permission rp ON rp.role_id = ur.role_id "
            + "JOIN core.permission p ON p.id = rp.permission_id WHERE ur.user_id = u.id AND p.key = ?)))",
            Boolean.class, callerId, permission));
    }

    /**
     * Refuses a caller who no longer holds the permission, or whose account is no longer active. The endpoint checked
     * it before the request waited for its turn, so call this after {@link #lock}.
     */
    static void requireStillHolds(JdbcTemplate jdbc, AhmsPrincipal actor, String permission) {
        if (!holdsNow(jdbc, actor, permission)) {
            throw new AccessDeniedException(permission + " is needed");
        }
    }

    static boolean holdsNow(JdbcTemplate jdbc, AhmsPrincipal actor, String permission) {
        return actor.holds(permission) && !lostSinceRequestStarted(jdbc, actor.userId(), permission);
    }

    /** A user who holds {@code role.manage} is changed only by someone who does too. Call after {@link #lock}. */
    static void requireMayTouch(JdbcTemplate jdbc, AhmsPrincipal actor, long userId) {
        Boolean roleManager = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM core.user_role ur "
            + "JOIN core.role_permission rp ON rp.role_id = ur.role_id "
            + "JOIN core.permission p ON p.id = rp.permission_id WHERE ur.user_id = ? AND p.key = ?)",
            Boolean.class, userId, ROLE_MANAGE);
        if (Boolean.TRUE.equals(roleManager) && !holdsNow(jdbc, actor, ROLE_MANAGE)) {
            throw new AccessDeniedException("role.manage is needed for this user");
        }
    }

    /**
     * Without {@code role.manage}, refuses a caller who does not hold every permission and store level the user has
     * (AHMS-289): a way into that account would give more than the caller has. Call after {@link #lock}.
     */
    public static void requireCovers(JdbcTemplate jdbc, PrincipalLoader principals, AhmsPrincipal actor, long userId) {
        if (holdsNow(jdbc, actor, ROLE_MANAGE)) {
            return;
        }
        principals.loadAnyStatus(userId).ifPresent(target -> {
            // Both what the request claims and what the account holds now, which may have shrunk while waiting.
            if (!covers(actor, target) || !stored(principals, actor).map(now -> covers(now, target)).orElse(true)) {
                throw new AccessDeniedException("this user has access the caller does not");
            }
        });
    }

    /** The caller's account as it is now; empty for a caller without one (test sign-in). */
    private static Optional<AhmsPrincipal> stored(PrincipalLoader principals, AhmsPrincipal actor) {
        return actor.userId().matches("\\d{1,18}")
            ? principals.load(Long.parseLong(actor.userId()))
            : Optional.empty();
    }

    /** A limited grant covers a limited one only; a full grant covers both. */
    private static boolean covers(AhmsPrincipal actor, AhmsPrincipal target) {
        return target.grants().entrySet().stream().allMatch(grant -> actor.holds(grant.getKey())
                && (!actor.isLimited(grant.getKey()) || grant.getValue()))
            && target.storeScope().entrySet().stream()
                .allMatch(level -> level.getValue().compareTo(actor.levelAt(level.getKey())) <= 0);
    }
}
