package com.zettab.ahms.refdata;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Request body to change an item: rename, reorder, activate or deactivate. The code never changes. */
public record RefItemChange(
    @NotNull @Valid RefLabels labels,
    @NotNull @Min(0) @Max(100000) Integer sortOrder,
    @NotNull Boolean active) {
}
