package com.zettab.ahms.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request body to assign a ward to a user. Ward codes are upper-case text until the ward table exists. */
public record NewUserWard(
    @NotBlank @Size(max = UserWardService.MAX_CODE_LENGTH) @Pattern(regexp = UserWardService.CODE_PATTERN) String wardCode) {
}
