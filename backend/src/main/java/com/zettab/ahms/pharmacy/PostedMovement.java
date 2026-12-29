package com.zettab.ahms.pharmacy;

import java.math.BigDecimal;

/** A ledger entry that was written. {@code baseQty} is signed; {@code unitCost} is per base unit, or null. */
public record PostedMovement(long ledgerId, long lotId, MovementType type, BigDecimal baseQty, BigDecimal unitCost) {
}
