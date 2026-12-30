package com.zettab.ahms.pharmacy.catalogue;

/**
 * A medicine as a prescription names it. No cost or price.
 *
 * @param unit the dispensed unit's code
 */
public record PrescribableItem(long itemId, String code, String nameEn, String nameSi, String nameTa, String unit,
        boolean externalOnly) {
}
