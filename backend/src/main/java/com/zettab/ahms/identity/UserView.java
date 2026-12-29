package com.zettab.ahms.identity;

import java.time.Instant;
import java.util.List;

/**
 * A staff account as the admin screen shows it. {@code status} is the stored status, except that an active user
 * without a password yet is {@code INVITED}.
 */
public record UserView(long id, String displayName, String username, String email, String status,
        boolean mfaEnabled, Instant lastSignInAt, String disabledReason, List<Role> roles) {

    public record Role(long id, String code, String name) {
    }
}
