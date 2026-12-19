package com.zettab.ahms.refdata;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request body to add an item. A missing sortOrder puts the item at the end of the list. */
public record NewRefItem(
    @NotBlank @Size(max = 49) @Pattern(regexp = "[A-Z0-9][A-Z0-9_]*") String code,
    @NotNull @Valid RefLabels labels,
    @Min(0) @Max(100000) Integer sortOrder) {
}
