package com.zettab.ahms.refdata;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request body to add an item. A missing sortOrder puts the item at the end of the list. */
public record NewRefItem(
    @NotBlank @Size(max = 60) @Pattern(regexp = "[A-Z0-9][A-Z0-9_]*") String code,
    @NotNull @Valid RefLabels labels,
    Integer sortOrder) {
}
