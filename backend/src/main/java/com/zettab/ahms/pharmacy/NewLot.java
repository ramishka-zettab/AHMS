package com.zettab.ahms.pharmacy;

import java.time.LocalDate;

/** The lot incoming goods belong to. It is created if the location has no lot of that number in use. */
public record NewLot(long itemId, String locationCode, String lotNo, LocalDate expiryDate, LotState state) {
}
