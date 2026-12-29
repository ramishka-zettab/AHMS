package com.zettab.ahms.identity.auth;

import java.time.Instant;

/** A new reset link's token, shown this once. */
public record ResetLinkView(String token, Instant expiresAt) {

    @Override
    public String toString() {
        return "ResetLinkView[expiresAt=" + expiresAt + "]";
    }
}
