package com.zettab.ahms.identity;

import com.zettab.ahms.security.ScopeLevel;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

/**
 * The user's own store levels to change. A store that is left out stays as it is, so a stale screen cannot bring
 * back access to another store; NONE removes the user's own access.
 */
public record StoreScopeRequest(@NotNull Map<String, @NotNull ScopeLevel> stores) {
}
