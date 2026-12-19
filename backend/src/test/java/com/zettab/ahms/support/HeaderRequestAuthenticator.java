package com.zettab.ahms.support;

import com.zettab.ahms.security.RequestAuthenticator;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

/** Test-only sign-in: the header {@code X-Test-User} names the signed-in user. Never on the production class path. */
public class HeaderRequestAuthenticator implements RequestAuthenticator {

    public static final String USER = "X-Test-User";

    @Override
    public Optional<Authentication> authenticate(HttpServletRequest request) {
        String user = request.getHeader(USER);
        if (user == null || user.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
    }
}
