package com.zettab.ahms.pharmacy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** A transfer as both ends see it: what was asked, sent and received, never either side's stock. Base units. */
public record TransferView(long id, String transferNo, String fromLocation, String toLocation, TransferStatus status,
                           String rejectReason, Instant requestedAt, Instant issuedAt, Instant receivedAt,
                           long lockVersion, List<Line> lines) {

    public record Line(long lineId, long itemId, String itemName, String baseUnitCode, BigDecimal qtyRequested,
                       List<Lot> lots) {
    }

    /** The received, damaged and short quantities are null until the receiver confirms. */
    public record Lot(long lotId, String lotNo, LocalDate expiryDate, BigDecimal qtyIssued, BigDecimal qtyReceived,
                      BigDecimal qtyDamaged, BigDecimal qtyShort) {
    }
}
