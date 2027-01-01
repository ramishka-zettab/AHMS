package com.zettab.ahms.treatment;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import org.hibernate.validator.constraints.Range;

/**
 * A therapy as the admin types it. The ranges are those of the CHECKs in V056.
 *
 * @param active null keeps it as it is; a new therapy is active
 * @param lockVersion the version being changed; ignored when creating
 */
public record TherapyRequest(
        @NotBlank @Size(max = 200) @Pattern(regexp = STORABLE) String nameEn,
        @Size(max = 200) @Pattern(regexp = STORABLE) String nameSi,
        @Size(max = 200) @Pattern(regexp = STORABLE) String nameTa,
        @NotNull @Range(min = 10, max = 180) Integer durationMinutes,
        @NotBlank @Size(max = 49) String roomType,
        @NotNull @Range(min = 1, max = 4) Integer staffCount,
        @NotNull Long priceItemId,
        @Size(max = 49) String defaultOil,
        @Digits(integer = 3, fraction = 1) BigDecimal defaultTemperatureC,
        @NotNull Boolean usesHeat,
        Boolean active,
        Long lockVersion) {

    /** PostgreSQL text cannot hold the NUL character. */
    private static final String STORABLE = "[^\\x00]*";

    public TherapyRequest {
        // Before validation: @NotBlank alone lets a name of Unicode spaces through, which would be stored empty.
        nameEn = nameEn == null ? null : nameEn.strip();
    }
}
