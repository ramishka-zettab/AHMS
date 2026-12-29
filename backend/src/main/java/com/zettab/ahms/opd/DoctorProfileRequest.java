package com.zettab.ahms.opd;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * @param userId     whose profile it is; required when creating, ignored when changing
 * @param genderCode an item of the {@code gender} reference list, or null
 * @param version    the one the profile was read with; required when changing, ignored when creating
 */
public record DoctorProfileRequest(Long userId,
        @NotBlank @Size(max = 50) @Pattern(regexp = WalkInRequest.STORABLE) String registrationNumber,
        @Size(max = 100) @Pattern(regexp = WalkInRequest.STORABLE) String title,
        @Size(max = 50) @Pattern(regexp = WalkInRequest.STORABLE) String room,
        @Size(max = 49) @Pattern(regexp = WalkInRequest.STORABLE) String genderCode,
        @NotNull Boolean active,
        Long version) {
}
