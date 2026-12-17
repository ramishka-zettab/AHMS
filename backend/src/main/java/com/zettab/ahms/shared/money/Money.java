package com.zettab.ahms.shared.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * An amount of money in LKR with exactly two decimals (matches numeric(14,2) in the database).
 * It never rounds silently: a value with more than two decimals is an error.
 * Multiplying (tax, discounts) is not offered here because the rounding rule is a business decision.
 * Code that reads an amount from a request must catch NumberFormatException and ArithmeticException and report
 * them as {@code InvalidInputException}, otherwise the client sees a 500.
 */
public record Money(BigDecimal amount) implements Comparable<Money> {

    public static final int SCALE = 2;
    /** Total digits of numeric(14,2): 12 before the decimal point and 2 after. */
    public static final int MAX_DIGITS = 14;

    public Money {
        Objects.requireNonNull(amount, "amount");
        // Judge the size first: setScale on something like 1E+500000000 would build an enormous number.
        if (amount.precision() - amount.scale() > MAX_DIGITS - SCALE) {
            throw new ArithmeticException("amount does not fit numeric(14,2)");
        }
        amount = amount.setScale(SCALE, RoundingMode.UNNECESSARY);
        if (amount.precision() > MAX_DIGITS) {
            throw new ArithmeticException("amount does not fit numeric(14,2)");   // never print the amount itself
        }
    }

    public static Money of(BigDecimal amount) {
        return new Money(amount);
    }

    public static Money of(String amount) {
        return new Money(new BigDecimal(amount));
    }

    public static Money zero() {
        return new Money(BigDecimal.ZERO);
    }

    public Money add(Money other) {
        return new Money(amount.add(other.amount));
    }

    public Money subtract(Money other) {
        return new Money(amount.subtract(other.amount));
    }

    public Money negate() {
        return new Money(amount.negate());
    }

    public boolean isNegative() {
        return amount.signum() < 0;
    }

    @Override
    public int compareTo(Money other) {
        return amount.compareTo(other.amount);
    }
}
