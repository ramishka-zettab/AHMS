package com.zettab.ahms.treatment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.Range;

/**
 * A package as the admin types it.
 *
 * @param active      null keeps it as it is; a new package is active
 * @param lockVersion the version being changed; ignored when creating
 */
public record PackageRequest(
        @NotBlank @Size(max = 200) @Pattern(regexp = STORABLE) String nameEn,
        @Size(max = 200) @Pattern(regexp = STORABLE) String nameSi,
        @Size(max = 200) @Pattern(regexp = STORABLE) String nameTa,
        @NotNull @Range(min = 1, max = 365) Integer days,
        @NotNull @Range(min = 1, max = 999) Integer sessions,
        @NotNull Long priceItemId,
        Boolean active,
        Long lockVersion) {

    /** PostgreSQL text cannot hold the NUL character. */
    private static final String STORABLE = "[^\\x00]*";

    public PackageRequest {
        // Before validation: @NotBlank alone lets a name of Unicode spaces through, which would be stored empty.
        nameEn = nameEn == null ? null : nameEn.strip();
    }
}
