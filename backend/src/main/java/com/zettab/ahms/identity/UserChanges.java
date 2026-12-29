package com.zettab.ahms.identity;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Changes to users and to what roles grant take turns (AHMS-137): each checks who holds what before it writes. The
 * lock is held until the transaction ends and is taken before any row lock.
 */
final class UserChanges {

    private static final long LOCK_KEY = 1_370_001L;

    private UserChanges() {
    }

    static void lock(JdbcTemplate jdbc) {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> { }, LOCK_KEY);
    }
}
