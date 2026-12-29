package com.zettab.ahms.pharmacy;

import java.math.BigDecimal;

/**
 * One movement of one lot. Exactly one of {@code lotId} and {@code newLot} is set.
 *
 * @param qty      signed (negative takes stock), in {@code unitCode}
 * @param unitCost cost of one {@code unitCode}; only for receipts, transfers in and production output; null when not
 *                 known
 */
public record StockLine(MovementType type, Long lotId, NewLot newLot, BigDecimal qty, String unitCode,
                        BigDecimal unitCost) {

    /** A movement of a lot that exists. */
    public static StockLine ofLot(MovementType type, long lotId, BigDecimal qty, String unitCode) {
        return new StockLine(type, lotId, null, qty, unitCode, null);
    }

    /** Goods coming in, by lot number. */
    public static StockLine intoLot(MovementType type, NewLot lot, BigDecimal qty, String unitCode,
                                    BigDecimal unitCost) {
        return new StockLine(type, null, lot, qty, unitCode, unitCost);
    }
}
