package com.zettab.ahms.pharmacy.count;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * A count sheet. Quantities are in each item's base unit.
 *
 * @param lines empty in lists
 */
public record StockCountView(long id, String location, StockCountStatus status, boolean blind, Instant startedAt,
                             Instant finishedAt, Instant approvedAt, long lockVersion, List<Line> lines) {

    /**
     * @param qtyExpected stock when the line was counted (at the start until then); null while a blind count is open
     * @param difference  counted less expected; null until counted, and while a blind count is open
     * @param recount     the lot moved after it was counted, so it must be counted again
     */
    public record Line(long lineId, long lotId, long itemId, String itemName, String lotNo, LocalDate expiryDate,
                       String baseUnit, BigDecimal qtyExpected, BigDecimal qtyCounted, BigDecimal difference,
                       String reasonCode, boolean recount) {
    }
}
