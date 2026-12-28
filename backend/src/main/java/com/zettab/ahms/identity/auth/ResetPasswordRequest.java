package com.zettab.ahms.identity.auth;

import jakarta.validation.constraints.NotBlank;

/** A missing token is answered like an unknown one; the password is never trimmed. */
record ResetPasswordRequest(String token, @NotBlank String newPassword) {

    @Override
    public String toString() {
        return "ResetPasswordRequest[]";
    }
}
