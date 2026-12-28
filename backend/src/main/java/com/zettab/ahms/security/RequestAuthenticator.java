package com.zettab.ahms.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.security.core.Authentication;

/**
 * The seam where sign-in plugs in. The security chain asks every bean of this type; the first one that returns an
 * {@link Authentication} signs the request in. The production implementation reads the access token
 * (AHMS-123, {@code identity.auth}).
 */
public interface RequestAuthenticator {

    /** The signed-in user for this request, or empty when this authenticator does not recognise the request. */
    Optional<Authentication> authenticate(HttpServletRequest request);
}
