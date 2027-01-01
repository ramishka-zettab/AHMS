package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.pharmacy.TransferView;
import java.util.List;

/**
 * The Store 1 dashboard (AHMS-150). {@code lowStock} and {@code expiringBatches} are complete; {@code requests}
 * holds only the latest 5.
 *
 * @param expiring        batches with stock that have expired or expire within {@code warningDays}
 * @param warningDays     the setting {@code limits.expiry_warning}; null when not set, which counts every batch
 * @param requestsToIssue pharmacy requests waiting; null when the caller may not see transfers
 */
public record Store1DashboardView(long items, long belowReorder, long expiring, Integer warningDays,
                                  Long requestsToIssue, List<StockItemView> lowStock,
                                  List<AlertLotView> expiringBatches, List<TransferView> requests) {
}
