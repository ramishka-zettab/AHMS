package com.zettab.ahms.security;

import org.springframework.security.access.AccessDeniedException;

/** The user holds the permission but the row, store or ward is outside their data scope. Answered with 403. */
public class ScopeViolationException extends AccessDeniedException {

    public ScopeViolationException(String message) {
        super(message);
    }
}
