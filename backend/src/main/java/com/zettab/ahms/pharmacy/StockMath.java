package com.zettab.ahms.pharmacy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/**
 * Quantity and cost arithmetic of the stock ledger. The magnitude of an input is bounded before any arithmetic: a
 * value such as 1E+500000000 is short to write and would take all the memory to scale.
 */
final class StockMath {

    /** The column types: quantities are numeric(12,3), costs numeric(14,4). */
    private static final int QTY_SCALE = 3;
    private static final int QTY_INTEGER_DIGITS = 9;
    private static final int COST_SCALE = 4;
    private static final int COST_INTEGER_DIGITS = 10;
    /** Far beyond anything a factor can bring back into range. */
    private static final int INPUT_DIGITS_LIMIT = 30;

    private StockMath() {
    }

    /** {@code qty} in the base unit, or empty when it would have to be rounded or does not fit. */
    static Optional<BigDecimal> toBase(BigDecimal qty, BigDecimal factor) {
        if (!bounded(qty)) {
            return Optional.empty();
        }
        BigDecimal base = qty.multiply(factor).stripTrailingZeros();
        if (base.scale() > QTY_SCALE || integerDigits(base) > QTY_INTEGER_DIGITS) {
            return Optional.empty();
        }
        return Optional.of(base.setScale(QTY_SCALE));
    }

    /** The cost of one base unit, or empty when it does not fit. */
    static Optional<BigDecimal> costPerBase(BigDecimal unitCost, BigDecimal factor) {
        if (!bounded(unitCost)) {
            return Optional.empty();
        }
        BigDecimal cost = unitCost.divide(factor, COST_SCALE, RoundingMode.HALF_UP);
        return integerDigits(cost) > COST_INTEGER_DIGITS ? Optional.empty() : Optional.of(cost);
    }

    /**
     * The moving average after {@code qty} (signed, base unit) worth {@code value} joins {@code onHand} at
     * {@code average}. A null value means the cost is not known, which never counts as zero.
     */
    static BigDecimal average(BigDecimal onHand, BigDecimal average, BigDecimal qty, BigDecimal value) {
        if (value == null) {
            return average;
        }
        if (average == null) {
            return qty.signum() > 0 ? value.divide(qty, COST_SCALE, RoundingMode.HALF_UP) : null;
        }
        BigDecimal total = onHand.add(qty);
        if (total.signum() <= 0) {
            return average;
        }
        BigDecimal result = onHand.multiply(average).add(value).divide(total, COST_SCALE, RoundingMode.HALF_UP);
        return result.signum() < 0 ? average : result;
    }

    /** Whether taking {@code qty} and its {@code value} back out leaves nothing to average, or less than nothing. */
    static boolean cannotBeUndone(BigDecimal onHand, BigDecimal average, BigDecimal qty, BigDecimal value) {
        if (value == null || average == null) {
            return false;
        }
        return onHand.add(qty).signum() <= 0 || onHand.multiply(average).add(value).signum() < 0;
    }

    private static boolean bounded(BigDecimal value) {
        return integerDigits(value) <= INPUT_DIGITS_LIMIT && value.scale() <= INPUT_DIGITS_LIMIT;
    }

    private static long integerDigits(BigDecimal value) {
        return (long) value.precision() - value.scale();
    }
}
