package com.zettab.ahms.treatment;


import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * @param userId     whose profile it is; required when creating, ignored when changing
 * @param genderCode an item of the {@code gender} list; the same-sex rule needs it
 * @param version    the one the profile was read with; required when changing, ignored when creating
 */
public record TherapistRequest(Long userId, @NotBlank @Size(max = 49) String genderCode, @NotNull Boolean active,
        Long version) {
}
