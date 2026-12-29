package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.pharmacy.LotState;
import java.math.BigDecimal;
import java.time.LocalDate;

/** A batch of one item that has stock. {@code expiring} means not expired but inside the warning period. */
public record LotView(long lotId, String lotNo, LocalDate expiryDate, LotState state, BigDecimal onHand,
                      boolean expired, boolean expiring) {
}
