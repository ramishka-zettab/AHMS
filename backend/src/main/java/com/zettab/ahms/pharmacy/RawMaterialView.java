package com.zettab.ahms.pharmacy;

import java.math.BigDecimal;

/**
 * A raw material. Quantities are in the base unit; weights are grams.
 *
 * @param defaultShelfLifeDays the setting of its kind, or null when none is set
 */
public record RawMaterialView(long id, String code, String nameEn, String nameSi, String kind, String baseUnit,
        String boughtUnit, BigDecimal bundleWeight, BigDecimal pieceWeight, BigDecimal reorderLevel,
        boolean containsMetal, boolean visha, boolean externalOnly, boolean active, long lockVersion,
        Integer defaultShelfLifeDays) {
}
