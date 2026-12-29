package com.zettab.ahms.identity;

import com.zettab.ahms.security.ScopeLevel;
import java.util.Map;

/** One role with everything the role screen shows. {@code canSee} and {@code cannotSee} are empty for new roles. */
public record RoleView(
    long id, String code, String name, String canSee, String cannotSee, long lockVersion,
    Map<String, GrantAccess> grants, Map<String, ScopeLevel> stores) {
}
