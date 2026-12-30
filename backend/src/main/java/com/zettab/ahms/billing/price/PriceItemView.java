package com.zettab.ahms.billing.price;

import java.math.BigDecimal;

/** An item with its price today (null when none is in force yet) and the change waiting for approval, if any. */
public record PriceItemView(long id, PriceCategory category, String nameEn, String nameSi, String nameTa,
        BigDecimal price, PriceVersionView pending) {
}
