package com.zettab.ahms.identity.auth;

import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Component;

/** Argon2id. Slow on purpose: never call it inside a database transaction. */
@Component
class PasswordHasher {

    private final Argon2PasswordEncoder encoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    /** Checked when there is no hash to check, so that case takes as long as a wrong password. */
    private final String dummyHash = encoder.encode(SecretTokens.create());

    String hash(String password) {
        return encoder.encode(password);
    }

    /** @param hash the stored hash, or null when there is none that may be used; the answer is then false */
    boolean matches(String password, String hash) {
        boolean matches = encoder.matches(password, hash != null ? hash : dummyHash);
        return matches && hash != null;
    }
}
