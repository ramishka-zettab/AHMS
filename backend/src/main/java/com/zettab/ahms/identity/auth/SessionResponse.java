package com.zettab.ahms.identity.auth;

import java.util.List;

/** What sign-in and refresh return; the shape is in docs/api/conventions.md. */
record SessionResponse(String accessToken, String refreshToken, User user, String lock) {

    record User(String id, String username, String displayName, List<Role> roles, List<String> permissions,
            long idleTimeoutSeconds, boolean mfaRequired) {
    }

    record Role(String code, String name) {
    }

    @Override
    public String toString() {
        return "SessionResponse[]";
    }
}
