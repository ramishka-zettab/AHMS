package com.zettab.ahms.identity;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;

/** A new staff account. The work email is also the sign-in name. */
public record NewUserRequest(
        @NotBlank @Size(max = 200) String name,
        // Stricter than @Email alone, which allows an address without a domain ending.
        @NotBlank @Size(max = 100) @Email(regexp = "[^@\\s]+@[^@\\s]+\\.[^@\\s.]{2,}") String email,
        @NotEmpty Set<@NotNull Long> roleIds) {
}
