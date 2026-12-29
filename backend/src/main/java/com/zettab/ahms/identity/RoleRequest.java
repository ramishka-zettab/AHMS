package com.zettab.ahms.identity;

import com.zettab.ahms.security.ScopeLevel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * A role as the admin saves it.
 *
 * @param grants      permission key to access; a key that is left out is not granted
 * @param stores      store code to level; a store that is left out has no access
 * @param lockVersion the version that was read; ignored when the role is created
 */
public record RoleRequest(
    @NotBlank @Size(max = 100) String name,
    @NotEmpty Map<String, @NotNull GrantAccess> grants,
    @NotNull Map<String, @NotNull ScopeLevel> stores,
    long lockVersion) {
}
