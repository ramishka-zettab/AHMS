package com.zettab.ahms.security;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The data-scope answers for one signed-in user: which store locations they may read or change, whether a limited
 * grant means "own records only", and which wards they belong to. Pure functions of the {@link AhmsPrincipal}; no
 * database access. Put the answers into queries with {@link ScopeSql}.
 *
 * <p>Rules: READ a store needs level VIEW or FULL. WRITE needs level FULL, the action permission, and that the
 * permission is not limited (an Admin's limited store grant is read-only until a store role adds the full grant).
 */
public final class DataScope {

    private final AhmsPrincipal principal;

    private DataScope(AhmsPrincipal principal) {
        this.principal = principal;
    }

    public static DataScope of(AhmsPrincipal principal) {
        return new DataScope(principal);
    }

    /** Store location codes the user may use for this access. Empty means none, never "all". */
    public Set<String> storeLocations(StoreAccess access, String actionKey) {
        return principal.storeScope().entrySet().stream()
            .filter(entry -> allows(entry.getValue(), access, actionKey))
            .map(Map.Entry::getKey)
            .collect(Collectors.toCollection(TreeSet::new));
    }

    /** @throws ScopeViolationException when the location is outside the user's scope for this access */
    public void requireStore(String location, StoreAccess access, String actionKey) {
        if (!allows(principal.levelAt(location), access, actionKey)) {
            throw new ScopeViolationException("store " + location + " is outside the user's scope");
        }
    }

    /** True when some role grants the key, full or limited. */
    public boolean holds(String key) {
        return principal.holds(key);
    }

    /** True when the user holds the key only in its limited form, so they may touch only records they own. */
    public boolean ownRecordsOnly(String key) {
        return principal.holds(key) && principal.isLimited(key);
    }

    /** @throws ScopeViolationException when the ward is not one of the user's wards */
    public void requireWard(String wardId) {
        if (wardId == null || !principal.wardIds().contains(wardId)) {
            throw new ScopeViolationException("ward " + wardId + " is outside the user's scope");
        }
    }

    public Set<String> wardIds() {
        return principal.wardIds();
    }

    private boolean allows(ScopeLevel level, StoreAccess access, String actionKey) {
        return switch (access) {
            case READ -> level == ScopeLevel.VIEW || level == ScopeLevel.FULL;
            case WRITE -> level == ScopeLevel.FULL && principal.holds(actionKey) && !principal.isLimited(actionKey);
        };
    }
}
