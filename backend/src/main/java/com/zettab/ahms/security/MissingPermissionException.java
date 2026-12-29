package com.zettab.ahms.security;

import org.springframework.security.access.AccessDeniedException;

/**
 * For a second permission checked in code, after the endpoint's {@code @PreAuthorize}: the user does not hold the key
 * at all. Answered with 403 and audited as a missing permission with the key.
 */
public class MissingPermissionException extends AccessDeniedException {

    private final String key;

    public MissingPermissionException(String key) {
        super("missing permission " + key);
        this.key = key;
    }

    String key() {
        return key;
    }
}
