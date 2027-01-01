package com.zettab.ahms.treatment;

import java.math.BigDecimal;

/** A therapy with its price today, from the price list; null when no price is in force yet. */
public record TherapyView(long id, String nameEn, String nameSi, String nameTa, int durationMinutes, String roomType,
        int staffCount, long priceItemId, BigDecimal price, String defaultOil, BigDecimal defaultTemperatureC,
        boolean usesHeat, boolean active, long lockVersion) {
}
