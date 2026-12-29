package com.zettab.ahms.pharmacy.catalogue;

import java.math.BigDecimal;

/** Body of "add a medicine" and "change a medicine". {@code active} and {@code lockVersion} matter for a change only. */
public record ItemRequest(
    String nameEn, String nameSi, String nameTa, String nameSanskrit, String formCode,
    Boolean rxOnly, Boolean containsMetal, Boolean visha, Boolean externalOnly,
    String boughtUnit, BigDecimal boughtFactor, String baseUnit, String dispensedUnit, BigDecimal dispensedFactor,
    BigDecimal costPrice, BigDecimal salePrice, BigDecimal reorderLevel, Boolean active, Long lockVersion) {

    ItemData data() {
        return new ItemData(nameEn, nameSi, nameTa, nameSanskrit, formCode, rxOnly, containsMetal, visha, externalOnly,
            boughtUnit, boughtFactor, baseUnit, dispensedUnit, dispensedFactor, costPrice, salePrice, reorderLevel);
    }
}
