package com.zettab.ahms.pharmacy.stock;

import java.time.LocalDate;

/**
 * The counts behind the alerts, as of the hospital's date.
 *
 * @param warningDays the setting {@code limits.expiry_warning}; null when not set, which counts every unexpired batch
 * @param lowStock    active items at or below their reorder level
 */
public record StockAlertsView(LocalDate asOf, Integer warningDays, long expired, long expiring, long lowStock) {
}
