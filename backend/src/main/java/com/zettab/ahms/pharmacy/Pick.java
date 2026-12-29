package com.zettab.ahms.pharmacy;

import java.math.BigDecimal;
import java.util.List;

/** Which lots to take, earliest expiry first. {@code shortfall} is what usable stock cannot cover, in the base unit. */
public record Pick(List<PickedLot> lots, String baseUnitCode, BigDecimal shortfall) {
}
