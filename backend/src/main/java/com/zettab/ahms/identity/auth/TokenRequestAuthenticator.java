package com.zettab.ahms.identity.auth;

import com.zettab.ahms.security.AhmsAuthentication;
import com.zettab.ahms.security.RequestAuthenticator;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/** Signs a request in from its {@code Authorization: Bearer} access token, while the token's session is live. */
@Component
class TokenRequestAuthenticator implements RequestAuthenticator {

    private static final String PREFIX = "Bearer ";

    private final AccessTokens tokens;
    private final AuthService auth;

    TokenRequestAuthenticator(AccessTokens tokens, AuthService auth) {
        this.tokens = tokens;
        this.auth = auth;
    }

    @Override
    public Optional<Authentication> authenticate(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return Optional.empty();
        }
        return tokens.read(header.substring(PREFIX.length()).strip())
            .flatMap(claims -> auth.principalFor(claims.userId(), claims.sessionId()))
            .map(AhmsAuthentication::new);
    }
}
