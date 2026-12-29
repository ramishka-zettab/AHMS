package com.zettab.ahms.pharmacy;

import java.math.BigDecimal;
import java.time.LocalDate;

/** How much to take from one lot, in the base unit. {@code nearExpiry}: within the warning days setting. */
public record PickedLot(long lotId, String lotNo, LocalDate expiryDate, BigDecimal qty, boolean nearExpiry) {
}
