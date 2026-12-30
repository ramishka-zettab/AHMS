package com.zettab.ahms.billing.price;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A new item with its first price. */
public record PriceItemRequest(@NotNull PriceCategory category, @NotBlank @Size(max = 200) @Pattern(regexp = PriceRequest.TEXT) String nameEn,
        @Size(max = 200) @Pattern(regexp = PriceRequest.TEXT) String nameSi,
        @Size(max = 200) @Pattern(regexp = PriceRequest.TEXT) String nameTa, @NotNull @Valid PriceRequest price) {
}
