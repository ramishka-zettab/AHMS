package com.zettab.ahms.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;

/** The roles a user is to have from now on, and why. */
public record UserRolesRequest(@NotEmpty Set<@NotNull Long> roleIds, @NotBlank @Size(max = 200) String reason) {
}
