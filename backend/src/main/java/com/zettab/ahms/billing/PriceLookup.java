package com.zettab.ahms.billing;

import com.zettab.ahms.shared.money.Money;
import java.time.LocalDate;
import java.util.Optional;

/**
 * The price list as billing sees it: the unit price of a price item on a date (versioned, effective-dated).
 * The price-list module (AHMS-86) provides the real bean; until then {@link ChargeService} uses a placeholder
 * that knows no prices, so every emit is refused rather than guessing a price.
 */
public interface PriceLookup {

    /** The unit price of the item on that date, or empty when the item has no price in effect then. */
    Optional<Money> unitPrice(long priceItemId, LocalDate on);
}
