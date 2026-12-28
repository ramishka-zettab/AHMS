package com.zettab.ahms.identity.auth;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

/**
 * The access token: a JWT signed with HS256 that names the user and the session and nothing else. Roles and
 * permissions are read from the database on every request.
 */
@Component
class AccessTokens {

    private static final int MIN_KEY_BYTES = 32;
    private static final String SESSION_CLAIM = "sid";

    private final Clock clock;
    private final NimbusJwtEncoder encoder;
    private final NimbusJwtDecoder decoder;

    AccessTokens(@Value("${ahms.security.jwt-secret}") String secret, Clock clock) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_KEY_BYTES) {
            throw new IllegalStateException("JWT_SECRET must be at least " + MIN_KEY_BYTES + " bytes long");
        }
        SecretKey key = new SecretKeySpec(bytes, "HmacSHA256");
        this.clock = clock;
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        // Replaces the default check, which allows a minute of clock difference and a token without an expiry.
        this.decoder.setJwtValidator(this::notExpired);
    }

    String issue(long userId, UUID sessionId, Duration lifetime) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
            .subject(String.valueOf(userId))
            .claim(SESSION_CLAIM, sessionId.toString())
            .issuedAt(now)
            .expiresAt(now.plus(lifetime))
            .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    }

    /** Empty for anything that is not an unexpired token of ours. */
    Optional<Claims> read(String token) {
        try {
            Jwt jwt = decoder.decode(token);
            return Optional.of(new Claims(Long.parseLong(jwt.getSubject()),
                UUID.fromString(jwt.getClaimAsString(SESSION_CLAIM))));
        } catch (RuntimeException e) {
            // Whatever is wrong with it, the caller is simply not signed in. The message is not logged: it can
            // quote the token.
            return Optional.empty();
        }
    }

    private OAuth2TokenValidatorResult notExpired(Jwt jwt) {
        boolean live = jwt.getExpiresAt() != null && clock.instant().isBefore(jwt.getExpiresAt());
        return live ? OAuth2TokenValidatorResult.success()
            : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }

    record Claims(long userId, UUID sessionId) {
    }
}
