package com.zettab.ahms.billing;

import com.zettab.ahms.shared.money.Money;
import java.util.Optional;

/**
 * The selling price of one dispensing unit of a medicine. Medicine prices stay on the medicine catalogue, not the
 * price list (AHMS-86). Implemented by {@code pharmacy.catalogue.CatalogueService}.
 */
public interface MedicinePriceLookup {

    /** The price now, or empty when the medicine has none. */
    Optional<Money> sellingPrice(long itemId);
}
