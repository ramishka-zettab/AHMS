package com.zettab.ahms.billing;

import com.zettab.ahms.shared.money.Money;
import java.time.LocalDate;
import java.util.Optional;

/**
 * The price list as billing sees it: the unit price of a price item on a date (versioned, effective-dated).
 * Implemented by {@code billing.price.PriceListService} (AHMS-86).
 */
public interface PriceLookup {

    /** The unit price of the item on that date, or empty when the item has no price in effect then. */
    Optional<Money> unitPrice(long priceItemId, LocalDate on);
}
