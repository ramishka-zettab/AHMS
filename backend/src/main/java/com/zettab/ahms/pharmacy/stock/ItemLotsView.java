package com.zettab.ahms.pharmacy.stock;

import java.util.List;

/** An item and its batches, earliest expiry first. */
public record ItemLotsView(StockItemView item, List<LotView> lots) {
}
