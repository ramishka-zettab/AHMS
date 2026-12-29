package com.zettab.ahms.pharmacy.catalogue;

import java.math.BigDecimal;

/**
 * The editable facts of a medicine, as the form or an import row gives them. Flags are objects: a missing answer is
 * refused, never read as "no". Cost and selling price are LKR per dispensing unit; the reorder level is in base units.
 */
public record ItemData(
    String nameEn, String nameSi, String nameTa, String nameSanskrit, String formCode,
    Boolean rxOnly, Boolean containsMetal, Boolean visha, Boolean externalOnly,
    String boughtUnit, BigDecimal boughtFactor, String baseUnit, String dispensedUnit, BigDecimal dispensedFactor,
    BigDecimal costPrice, BigDecimal salePrice, BigDecimal reorderLevel) {
}
