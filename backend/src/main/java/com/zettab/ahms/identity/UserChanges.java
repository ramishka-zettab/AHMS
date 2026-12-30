package com.zettab.ahms.identity;

import com.zettab.ahms.security.AhmsPrincipal;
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
}
