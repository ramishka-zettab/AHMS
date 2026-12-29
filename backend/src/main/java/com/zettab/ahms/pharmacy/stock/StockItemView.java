package com.zettab.ahms.pharmacy.stock;

import java.math.BigDecimal;

/**
 * One item at a location. Quantities are in the base unit.
 *
 * @param onHand       everything there, expired and held stock included
 * @param usable       what may still be given out: AVAILABLE and not expired
 * @param reorderLevel the location's level from the catalogue; null when it has none
 * @param low          an active item whose usable stock is at or below that level
 */
public record StockItemView(long itemId, String code, String nameEn, String nameSi, String nameTa, String baseUnit,
                            BigDecimal onHand, BigDecimal usable, BigDecimal reorderLevel, boolean low) {
}
