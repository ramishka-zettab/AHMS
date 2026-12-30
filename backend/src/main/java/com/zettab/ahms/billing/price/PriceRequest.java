package com.zettab.ahms.billing.price;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/** A price of an item from a date on, and why. */
public record PriceRequest(@NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal amount,
        @NotNull LocalDate effectiveFrom, @NotBlank @Size(max = 500) String reason) {
}
