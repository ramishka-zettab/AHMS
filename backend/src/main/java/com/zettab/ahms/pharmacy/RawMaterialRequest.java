package com.zettab.ahms.pharmacy;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * A raw material as sent by a client or read from an import row. Weights are average grams of one bundle or piece.
 * The safety flags have no default: a forgotten one must fail, not read as "safe".
 *
 * @param lockVersion the version being changed; ignored when creating
 */
public record RawMaterialRequest(
        @NotBlank @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]*") String code,
        @NotBlank @Size(max = 200) @Pattern(regexp = STORABLE) String nameEn,
        @Size(max = 200) @Pattern(regexp = STORABLE) String nameSi,
        @NotBlank @Size(max = 49) String kind,
        @NotBlank @Pattern(regexp = "G|ML") String baseUnit,
        @NotBlank @Pattern(regexp = "G|KG|ML|L|BUNDLE|PIECE") String boughtUnit,
        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 9, fraction = 3) BigDecimal bundleWeight,
        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 9, fraction = 3) BigDecimal pieceWeight,
        @DecimalMin("0") @Digits(integer = 9, fraction = 3) BigDecimal reorderLevel,
        @NotNull Boolean containsMetal,
        @NotNull Boolean visha,
        @NotNull Boolean externalOnly,
        Boolean active,
        Long lockVersion) {

    /** PostgreSQL text cannot hold the NUL character. */
    private static final String STORABLE = "[^\\x00]*";

    public RawMaterialRequest {
        // Before validation: @NotBlank alone lets a name of Unicode spaces through, which would be stored empty.
        nameEn = nameEn == null ? null : nameEn.strip();
    }
}
