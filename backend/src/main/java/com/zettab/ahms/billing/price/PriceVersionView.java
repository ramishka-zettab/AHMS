package com.zettab.ahms.billing.price;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * One recorded price. {@code previousAmount} is the price it replaced or would replace: the one in force on its date
 * just before it, null for a first price.
 */
public record PriceVersionView(long id, BigDecimal amount, BigDecimal previousAmount, LocalDate effectiveFrom,
        String reason, String status, String proposedBy, String proposedByName, Instant proposedAt, String decidedBy,
        String decidedByName, Instant decidedAt) {
}
