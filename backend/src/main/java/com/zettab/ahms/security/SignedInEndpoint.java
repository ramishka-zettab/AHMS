package com.zettab.ahms.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * For an endpoint every signed-in user may call, whatever their roles, because it acts on the caller's own account
 * only (AHMS-258). No permission key fits: an administrator must not be able to take it away. Never for reading or
 * changing hospital data or anyone else's account; those need {@code hasPermission}. Method level only, so each use
 * is visible where it is made.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@PreAuthorize("isAuthenticated()")
public @interface SignedInEndpoint {
}
