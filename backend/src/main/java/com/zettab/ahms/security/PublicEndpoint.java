package com.zettab.ahms.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an endpoint (or a whole controller) that is meant to be reachable without a permission check, so the
 * architecture test accepts it. Opening a path to anonymous callers also needs an entry in {@link SecurityConfig};
 * this annotation only records the decision. Nothing uses it yet.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface PublicEndpoint {
}
