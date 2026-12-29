package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.pharmacy.LotState;
import java.math.BigDecimal;
import java.time.LocalDate;

/** An expired or soon to expire batch with stock, with the item it is of. */
public record AlertLotView(long itemId, String code, String nameEn, String nameSi, String nameTa, String baseUnit,
                           long lotId, String lotNo, LocalDate expiryDate, LotState state, BigDecimal onHand) {
}
