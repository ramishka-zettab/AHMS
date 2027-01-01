package com.zettab.ahms.pharmacy.stock;

import java.math.BigDecimal;

/**
 * One item in the Head Office store. {@code unit} and {@code cartonSize} come from the store's item list and are null
 * for an item that is not on it.
 */
public record Store1ItemView(StockItemView stock, String unit, BigDecimal cartonSize) {
}
