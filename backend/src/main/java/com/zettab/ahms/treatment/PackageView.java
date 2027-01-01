package com.zettab.ahms.treatment;

import java.math.BigDecimal;

/**
 * A package the hospital sells.
 *
 * @param price today's price from the price list, or null before its first date
 */
public record PackageView(long id, String nameEn, String nameSi, String nameTa, int days, int sessions,
        long priceItemId, BigDecimal price, boolean active, long lockVersion) {
}
