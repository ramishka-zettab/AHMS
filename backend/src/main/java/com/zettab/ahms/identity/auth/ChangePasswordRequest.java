package com.zettab.ahms.identity.auth;

import jakarta.validation.constraints.NotBlank;

/** Neither password is trimmed. */
record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank String newPassword) {

    @Override
    public String toString() {
        return "ChangePasswordRequest[]";
    }
}
