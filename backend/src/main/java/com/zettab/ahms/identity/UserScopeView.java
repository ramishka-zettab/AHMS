package com.zettab.ahms.identity;

import com.zettab.ahms.security.ScopeLevel;
import java.util.List;
import java.util.Map;

/** A user's store access: what was set on the user, and what their roles give. The higher one applies. */
public record UserScopeView(
    long userId, String username, String displayName, List<String> roles,
    Map<String, ScopeLevel> own, Map<String, ScopeLevel> fromRoles) {
}
