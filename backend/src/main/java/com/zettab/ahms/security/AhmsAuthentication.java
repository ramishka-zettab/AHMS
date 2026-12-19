package com.zettab.ahms.security;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;

/** A signed-in request: carries the {@link AhmsPrincipal}. Permissions come from the principal, not authorities. */
public class AhmsAuthentication extends AbstractAuthenticationToken {

    private final transient AhmsPrincipal principal;

    public AhmsAuthentication(AhmsPrincipal principal) {
        super(List.of());
        this.principal = principal;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public AhmsPrincipal getPrincipal() {
        return principal;
    }

    @Override
    public String getName() {
        return principal.userId();
    }
}
