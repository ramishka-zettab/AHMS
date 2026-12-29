package com.zettab.ahms.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code reason} is a code from the {@code user_disable_reason} list. */
public record DisableUserRequest(@NotBlank @Size(max = 49) String reason) {
}
