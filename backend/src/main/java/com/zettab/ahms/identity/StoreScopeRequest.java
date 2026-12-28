package com.zettab.ahms.identity;

import com.zettab.ahms.security.ScopeLevel;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

/** A user's own store levels. A store that is left out, or NONE, removes the user's own access. */
public record StoreScopeRequest(@NotNull Map<String, @NotNull ScopeLevel> stores) {
}
