package com.zettab.ahms.security;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes the audit row for a refused request in its own transaction, so it stays when the request rolls back. */
@Component
public class AccessRefusalAuditor {

    static final String ACTION = "ACCESS_REFUSED";
    static final String ENTITY = "api";
    static final String MISSING_PERMISSION = "MISSING_PERMISSION";
    static final String OUTSIDE_SCOPE = "OUTSIDE_SCOPE";

    private final AuditService audit;

    AccessRefusalAuditor(AuditService audit) {
        this.audit = audit;
    }

    /**
     * @param path the request path without the query string (a query can carry personal data)
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void refused(String userId, String reason, String permissionOrNull, String method, String path) {
        Map<String, String> details = new HashMap<>();
        details.put("reason", reason);
        if (permissionOrNull != null) {
            details.put("permission", permissionOrNull);
        }
        details.put("method", method);
        details.put("path", path);
        audit.record(new AuditEvent(userId, null, null, ACTION, ENTITY, null, null, null, details));
    }
}
