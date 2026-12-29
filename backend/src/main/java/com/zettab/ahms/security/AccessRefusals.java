package com.zettab.ahms.security;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Turns a refused request into an audit row. Used by the MVC handler and by the security chain. */
@Component
public class AccessRefusals {

    private static final Logger LOG = LoggerFactory.getLogger(AccessRefusals.class);
    private static final String UNKNOWN_USER = "unknown";

    private final AccessRefusalAuditor auditor;

    AccessRefusals(AccessRefusalAuditor auditor) {
        this.auditor = auditor;
    }

    /** Never throws: a failed audit write must not turn a 403 into a 500. It is logged (class name only). */
    public void record(HttpServletRequest request, AccessDeniedException cause) {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            String user = auth != null && auth.getName() != null && !auth.getName().isBlank()
                ? auth.getName() : UNKNOWN_USER;
            boolean scope = cause instanceof ScopeViolationException;
            Object denied = cause instanceof MissingPermissionException missing ? missing.key()
                : request.getAttribute(AhmsPermissionEvaluator.DENIED_PERMISSION_ATTRIBUTE);
            auditor.refused(user,
                scope ? AccessRefusalAuditor.OUTSIDE_SCOPE : AccessRefusalAuditor.MISSING_PERMISSION,
                denied == null ? null : denied.toString(), request.getMethod(), request.getRequestURI());
        } catch (RuntimeException e) {
            LOG.error("Could not audit a refused request: {}", e.getClass().getName());
        }
    }
}
