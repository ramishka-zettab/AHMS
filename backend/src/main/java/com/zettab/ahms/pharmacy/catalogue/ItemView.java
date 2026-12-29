package com.zettab.ahms.pharmacy.catalogue;

import java.math.BigDecimal;

/** A medicine as the catalogue shows it. It carries no stock quantity. */
public record ItemView(
    long id, String code, String nameEn, String nameSi, String nameTa, String nameSanskrit, String formCode,
    boolean rxOnly, boolean containsMetal, boolean visha, boolean externalOnly,
    String boughtUnit, BigDecimal boughtFactor, String baseUnit, String dispensedUnit, BigDecimal dispensedFactor,
    BigDecimal costPrice, BigDecimal salePrice, BigDecimal reorderLevel, boolean active, boolean formLocked,
    long lockVersion) {
}
