package com.zettab.ahms.billing.price;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/** A price of an item from a date on, and why. */
// The maximum is checked as well as the digits: an exponent such as 1e2147483647 overflows the digit count.
public record PriceRequest(
        @NotNull @DecimalMin("0") @DecimalMax("999999999999.99") @Digits(integer = 12, fraction = 2) BigDecimal amount,
        @NotNull LocalDate effectiveFrom, @NotBlank @Size(max = 500) @Pattern(regexp = PriceRequest.TEXT) String reason) {

    /** Anything but NUL, which PostgreSQL cannot store. */
    static final String TEXT = "[^\\x00]*";
}
