package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.pharmacy.MovementType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * One movement in the ledger. No cost.
 *
 * @param balance    what the location had of the item after this entry, over all lots, in posting order
 * @param eventAt    when it happened; earlier than {@code enteredAt} for an offline action
 * @param reversesId the entry this one corrects, or null
 */
public record LedgerEntryView(long id, Instant eventAt, Instant enteredAt, MovementType type, BigDecimal qty,
                              BigDecimal balance, String lotNo, LocalDate expiryDate, String refType, String refId,
                              Long reversesId) {
}
