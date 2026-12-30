package com.zettab.ahms.billing.price;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** A new item with its first price. */
public record PriceItemRequest(@NotNull PriceCategory category, @NotBlank @Size(max = 200) String nameEn,
        @Size(max = 200) String nameSi, @Size(max = 200) String nameTa, @NotNull @Valid PriceRequest price) {
}
