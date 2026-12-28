package com.zettab.ahms.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.zettab.ahms.settings.SettingKeys;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import tools.jackson.databind.JsonNode;

/** AHMS-123: what keeps a session alive and what ends it: refresh, reuse, idle time, sign-out and token checks. */
class SessionIT extends AuthItSupport {

    @Value("${ahms.security.jwt-secret}")
    String secret;

    private Instant lastSeen(Account account) {
        return jdbc.queryForObject("SELECT last_seen_at FROM core.auth_session WHERE user_id = ?",
            java.sql.Timestamp.class, account.id()).toInstant();
    }

    private String endReason(Account account) {
        return jdbc.queryForObject("SELECT end_reason FROM core.auth_session WHERE user_id = ?", String.class,
            account.id());
    }

    @Test
    void refreshReplacesTheRefreshToken() throws Exception {
        Account account = newAccount();
        JsonNode first = signIn(account);
        HttpResponse<String> response = refresh(refreshToken(first));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        JsonNode second = json(response);
        assertThat(refreshToken(second)).isNotEqualTo(refreshToken(first));
        assertThat(second.get("user").get("id").asString()).isEqualTo(String.valueOf(account.id()));
        assertThat(probe(second)).isEqualTo(404);
        assertThat(refresh(refreshToken(second)).statusCode()).isEqualTo(200);
    }

    @Test
    void aReplacedRefreshTokenRevokesTheWholeSession() throws Exception {
        Account account = newAccount();
        JsonNode first = signIn(account);
        JsonNode second = json(refresh(refreshToken(first)));

        assertThat(refresh(refreshToken(first)).statusCode()).isEqualTo(401);

        assertThat(refresh(refreshToken(second)).statusCode()).isEqualTo(401);
        assertThat(probe(second)).isEqualTo(401);
        assertThat(endReason(account)).isEqualTo("TOKEN_REUSE");
        refresh(refreshToken(first));
        assertThat(actions(account.id())).containsExactly("LOGIN_SUCCEEDED", "SESSION_REVOKED");
    }

    @Test
    void anUnknownRefreshTokenIsRefused() throws Exception {
        assertThat(refresh("not-a-token").statusCode()).isEqualTo(401);
        assertThat(refresh("").statusCode()).isEqualTo(401);
        assertThat(send("POST", REFRESH, "{}").statusCode()).isEqualTo(401);
    }

    @Test
    void twoRefreshesAtTheSameMomentLetExactlyOneWin() throws Exception {
        for (int round = 0; round < 5; round++) {
            Account account = newAccount();
            String token = refreshToken(signIn(account));
            assertThat(LoginIT.together(2, () -> refresh(token).statusCode())).containsExactlyInAnyOrder(200, 401);
        }
    }

    @Test
    void anIdleSessionIsRefusedForRequestsAndRefresh() throws Exception {
        clock.freeze();
        Account account = newAccount();
        JsonNode session = signIn(account);
        settings.set(SettingKeys.SECURITY_ACCESS_TOKEN_LIFETIME, "60");
        session = json(refresh(refreshToken(session)));

        clock.advance(Duration.ofMinutes(15));
        assertThat(probe(session)).isEqualTo(404);   // exactly the timeout is still allowed, and counts as contact

        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        assertThat(probe(session)).isEqualTo(401);
        assertThat(refresh(refreshToken(session)).statusCode()).isEqualTo(401);
        assertThat(probe(session)).isEqualTo(401);   // the refused requests did not bring it back
    }

    @Test
    void anOrdinaryRequestWritesLastSeenOnlyAfterATenthOfTheTimeout() throws Exception {
        clock.freeze();
        Account account = newAccount();
        JsonNode session = signIn(account);
        Instant signedIn = lastSeen(account);

        clock.advance(Duration.ofSeconds(90));
        probe(session);
        assertThat(lastSeen(account)).isEqualTo(signedIn);

        clock.advance(Duration.ofSeconds(1));
        probe(session);
        assertThat(lastSeen(account)).isEqualTo(signedIn.plusSeconds(91));

        clock.advance(Duration.ofSeconds(1));
        refresh(refreshToken(session));
        assertThat(lastSeen(account)).isEqualTo(signedIn.plusSeconds(92));
    }

    @Test
    void signOutEndsTheSessionAtOnce() throws Exception {
        Account account = newAccount();
        JsonNode session = signIn(account);

        HttpResponse<String> response = post(LOGOUT, Map.of("refreshToken", refreshToken(session)));
        assertThat(response.statusCode()).isEqualTo(204);

        assertThat(probe(session)).isEqualTo(401);
        assertThat(refresh(refreshToken(session)).statusCode()).isEqualTo(401);
        assertThat(endReason(account)).isEqualTo("LOGOUT");
        assertThat(post(LOGOUT, Map.of("refreshToken", refreshToken(session))).statusCode()).isEqualTo(204);
        assertThat(actions(account.id())).containsExactly("LOGIN_SUCCEEDED", "LOGOUT");
    }

    @Test
    void signOutWithATokenThatWasJustReplacedStillEndsTheSession() throws Exception {
        Account account = newAccount();
        JsonNode first = signIn(account);
        JsonNode second = json(refresh(refreshToken(first)));

        assertThat(post(LOGOUT, Map.of("refreshToken", refreshToken(first))).statusCode()).isEqualTo(204);
        assertThat(probe(second)).isEqualTo(401);
    }

    @Test
    void signOutWithAnUnknownTokenAnswersTheSame() throws Exception {
        assertThat(post(LOGOUT, Map.of("refreshToken", "unknown")).statusCode()).isEqualTo(204);
        assertThat(send("POST", LOGOUT, "{}").statusCode()).isEqualTo(204);
    }

    @Test
    void disablingLockingAndRoleChangesApplyAtTheNextRequest() throws Exception {
        Account account = newAccount();
        JsonNode session = signIn(account);
        String path = "/api/v1/admin/users/" + account.id() + "/wards";
        assertThat(getAs(path, session).statusCode()).isEqualTo(403);

        addRole(account.id(), "ADMIN");
        assertThat(getAs(path, session).statusCode()).isEqualTo(200);
        jdbc.update("DELETE FROM core.user_role WHERE user_id = ?", account.id());
        assertThat(getAs(path, session).statusCode()).isEqualTo(403);

        for (String status : List.of("LOCKED", "DISABLED")) {
            setStatus(account.id(), status);
            assertThat(probe(session)).as(status).isEqualTo(401);
            assertThat(refresh(refreshToken(session)).statusCode()).as(status).isEqualTo(401);
        }
    }

    @Test
    void anExpiredAccessTokenIsRefusedWithNoLeeway() throws Exception {
        clock.freeze();
        settings.set(SettingKeys.SECURITY_ACCESS_TOKEN_LIFETIME, "1");
        JsonNode session = signIn(newAccount());

        clock.advance(Duration.ofSeconds(59));
        assertThat(probe(session)).isEqualTo(404);
        clock.advance(Duration.ofSeconds(1));
        assertThat(probe(session)).isEqualTo(401);
        assertThat(json(refresh(refreshToken(session))).has("accessToken")).isTrue();
    }

    @Test
    void theAccessTokenNamesOnlyTheUserAndTheSession() throws Exception {
        clock.freeze();
        Account account = newAccount("ADMIN");
        String token = signIn(account).get("accessToken").asString();
        JsonNode claims = json(new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8));

        assertThat(claims.propertyNames()).containsExactlyInAnyOrder("sub", "sid", "iat", "exp");
        assertThat(claims.get("sub").asString()).isEqualTo(String.valueOf(account.id()));
        assertThat(claims.get("exp").asLong() - claims.get("iat").asLong()).isEqualTo(900);
    }

    @Test
    void aTokenThatIsNotOursIsNotSignedIn() throws Exception {
        Account account = newAccount();
        String token = signIn(account).get("accessToken").asString();
        String sid = jdbc.queryForObject("SELECT id::text FROM core.auth_session WHERE user_id = ?", String.class,
            account.id());
        String sub = String.valueOf(account.id());
        Instant now = clock.instant();
        Consumer<JwtClaimsSet.Builder> good = c -> c.subject(sub).claim("sid", sid).issuedAt(now)
            .expiresAt(now.plusSeconds(60));
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        byte[] foreign = new byte[64];
        new SecureRandom().nextBytes(foreign);

        assertThat(bearer(signed(key, MacAlgorithm.HS256, good))).isEqualTo(404);   // proves the forger works

        String[] parts = token.split("\\.");
        String none = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        List<String> bad = List.of(
            signed(foreign, MacAlgorithm.HS256, good),
            signed(foreign, MacAlgorithm.HS512, good),
            none + "." + parts[1] + ".",
            parts[0] + "." + parts[1] + ".AAAA",
            signed(key, MacAlgorithm.HS256, c -> c.subject(sub).claim("sid", sid).issuedAt(now)),
            signed(key, MacAlgorithm.HS256, c -> c.claim("sid", sid).expiresAt(now.plusSeconds(60))),
            signed(key, MacAlgorithm.HS256, c -> c.subject(sub).expiresAt(now.plusSeconds(60))),
            signed(key, MacAlgorithm.HS256, c -> c.subject("abc").claim("sid", sid).expiresAt(now.plusSeconds(60))),
            signed(key, MacAlgorithm.HS256, c -> c.subject(sub).claim("sid", "abc").expiresAt(now.plusSeconds(60))),
            signed(key, MacAlgorithm.HS256, c -> c.subject(sub).claim("sid", 5).expiresAt(now.plusSeconds(60))),
            signed(key, MacAlgorithm.HS256, c -> c.subject(sub).claim("sid", UUID.randomUUID().toString())
                .expiresAt(now.plusSeconds(60))),
            signed(key, MacAlgorithm.HS256, c -> c.subject(String.valueOf(account.id() + 1)).claim("sid", sid)
                .expiresAt(now.plusSeconds(60))),
            "garbage", "a.b.c", "");
        for (String candidate : bad) {
            HttpResponse<String> response = send("GET", SIGNED_IN_PROBE, null, "Authorization", "Bearer " + candidate);
            assertThat(response.statusCode()).as(candidate).isEqualTo(401);
            assertThat(json(response).get("code").asString()).isEqualTo("UNAUTHORIZED");
        }
        assertThat(send("GET", SIGNED_IN_PROBE, null, "Authorization", token).statusCode()).isEqualTo(401);
    }

    @Test
    void onlyPostIsOpenOnTheSignInPaths() throws Exception {
        for (String path : List.of(LOGIN, REFRESH, LOGOUT, RESET)) {
            assertThat(send("GET", path, null).statusCode()).as(path).isEqualTo(401);
        }
    }

    private int bearer(String token) throws Exception {
        return send("GET", SIGNED_IN_PROBE, null, "Authorization", "Bearer " + token).statusCode();
    }

    private static String signed(byte[] key, MacAlgorithm algorithm, Consumer<JwtClaimsSet.Builder> claims) {
        JwtClaimsSet.Builder builder = JwtClaimsSet.builder();
        claims.accept(builder);
        SecretKeySpec secretKey = new SecretKeySpec(key, "HmacSHA256");
        return new NimbusJwtEncoder(new ImmutableSecret<>(secretKey))
            .encode(JwtEncoderParameters.from(JwsHeader.with(algorithm).build(), builder.build())).getTokenValue();
    }
}
