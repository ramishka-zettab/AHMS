package com.zettab.ahms.treatment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * A package sold at one of today's visits. The visit says who the patient is and whether they pay.
 *
 * @param requestKey made by the screen once per sale, so a double click sells one package
 */
public record SaleRequest(@NotNull Long visitId, @NotNull Long packageId,
        @NotBlank @Size(max = 100) @Pattern(regexp = "[^\\x00]*") String requestKey) {
}
