package com.zettab.ahms.ipd;

import com.zettab.ahms.billing.PayerType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * A ward as typed by the admin.
 *
 * @param code     as users are assigned to it; fixed once created, like {@code wardType}
 * @param sexCode  an item of the list {@code gender}; required for a non-paying ward
 * @param version  the version it was read at; for a change only
 */
public record WardRequest(@NotBlank @Size(max = 50) @Pattern(regexp = "[A-Z0-9][A-Z0-9_]*") String code,
        @NotBlank @Size(max = 200) @Pattern(regexp = "[^\\x00]*") String name, @NotNull PayerType wardType,
        @Size(max = 49) String sexCode, @NotNull Boolean active, Long version) {

    public WardRequest {
        // Before validation: @NotBlank alone lets a name of Unicode spaces through, which would be stored empty.
        name = name == null ? null : name.strip();
        sexCode = sexCode == null || sexCode.isBlank() ? null : sexCode;
    }
}
