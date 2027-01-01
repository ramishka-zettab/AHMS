package com.zettab.ahms.pharmacy.catalogue;

import java.math.BigDecimal;
import java.util.List;

/**
 * A medicine as the counter dispenses it.
 *
 * @param names          every name it is known by, for the allergy match
 * @param dispensedFactor base units in one dispensing unit, as the catalogue has it now
 */
public record DispensingItem(long itemId, String nameEn, List<String> names, String baseUnit,
        BigDecimal dispensedFactor) {
}
