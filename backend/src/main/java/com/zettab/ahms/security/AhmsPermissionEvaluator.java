package com.zettab.ahms.security;

import java.io.Serializable;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.core.Authentication;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Answers {@code hasPermission(null, '<key>')}: true when the signed-in principal holds the key, full or limited
 * (a limited grant is narrowed later by {@link DataScope}). A user who holds nothing, or is not an
 * {@link AhmsPrincipal}, is refused. The refused key is kept on the request so the audit row can name it.
 */
public class AhmsPermissionEvaluator implements PermissionEvaluator {

    static final String DENIED_PERMISSION_ATTRIBUTE = "ahms.denied.permission";

    @Override
    public boolean hasPermission(Authentication authentication, Object target, Object permission) {
        String key = String.valueOf(permission);
        boolean allowed = authentication != null && authentication.getPrincipal() instanceof AhmsPrincipal principal
            && principal.holds(key);
        if (!allowed) {
            RequestAttributes request = RequestContextHolder.getRequestAttributes();
            if (request != null) {
                request.setAttribute(DENIED_PERMISSION_ATTRIBUTE, key, RequestAttributes.SCOPE_REQUEST);
            }
        }
        return allowed;
    }

    @Override
    public boolean hasPermission(Authentication authentication, Serializable targetId, String targetType,
            Object permission) {
        return hasPermission(authentication, null, permission);
    }
}
