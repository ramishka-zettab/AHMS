package com.zettab.ahms.security;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import java.util.Collection;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Logs each view of a store by someone who may read it but not work in it (AHMS-150): the plan's "Admin: store data
 * read-only, and every view is logged". It goes by the store level, never by a role name. A store's own keeper holds
 * the store in full and is not logged.
 */
@Component
public class StoreViewLog {

    private static final String ACTION = "STORE_VIEWED";
    private static final String ENTITY = "store";

    private final AuditService audit;

    StoreViewLog(AuditService audit) {
        this.audit = audit;
    }

    /**
     * Call after the data was read and before it is returned, outside a read-only transaction: when the row cannot be
     * written, nothing is shown.
     *
     * @param locations the stores the answer is about; those the user holds in full, or not at all, are skipped
     * @param view      a code for what was looked at, never data from it
     */
    public void viewed(AhmsPrincipal principal, Collection<String> locations, String view, String ip) {
        locations.stream().distinct().filter(location -> principal.levelAt(location) == ScopeLevel.VIEW)
            .forEach(location -> audit.record(new AuditEvent(principal.userId(), null, ip, ACTION, ENTITY, location,
                null, null, Map.of("view", view))));
    }
}
