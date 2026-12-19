package com.zettab.ahms.security;

import java.util.Map;
import java.util.Set;

/**
 * The signed-in user as the authorisation layer sees them. Immutable.
 *
 * @param userId     the user id (core.app_user.id) as text
 * @param grants     permission key to {@code limited}; a key is present only when some role grants it
 * @param storeScope store location code to the level the user has there
 * @param wardIds    ward codes the user is assigned to (core.user_ward); empty when none
 */
public record AhmsPrincipal(
    String userId, Map<String, Boolean> grants, Map<String, ScopeLevel> storeScope, Set<String> wardIds) {

    public AhmsPrincipal {
        grants = Map.copyOf(grants);
        storeScope = Map.copyOf(storeScope);
        wardIds = Set.copyOf(wardIds);
    }

    public boolean holds(String key) {
        return grants.containsKey(key);
    }

    /** True when the key is granted only in the narrowed ("limited") form. False when full or not granted. */
    public boolean isLimited(String key) {
        return grants.getOrDefault(key, false);
    }

    public ScopeLevel levelAt(String location) {
        return location == null ? ScopeLevel.NONE : storeScope.getOrDefault(location, ScopeLevel.NONE);
    }
}
