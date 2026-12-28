package com.zettab.ahms.identity.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The password's length limit is checked by {@link PasswordRules}, so a rejected value never reaches a binding error. */
record LoginRequest(@NotBlank @Size(max = PasswordRules.MAX_USERNAME) String username, @NotBlank String password) {

    @Override
    public String toString() {
        return "LoginRequest[]";
    }
}
