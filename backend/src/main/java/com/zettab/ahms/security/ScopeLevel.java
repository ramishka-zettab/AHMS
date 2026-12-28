package com.zettab.ahms.security;

/** How much of one store location a user may see or change. Stored in {@code core.user_store_scope.level}. */
public enum ScopeLevel {
    NONE, VIEW, FULL;

    /** The wider of the two; the constants are declared from narrowest to widest. */
    public static ScopeLevel higher(ScopeLevel a, ScopeLevel b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
