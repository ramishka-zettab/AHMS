package com.zettab.ahms.pharmacy.dispense;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * One dispensing. {@code status} is the prescription's; {@code waitingLines} have not been given yet. Quantities are in
 * the unit stock is kept in.
 */
public record DispensingView(long dispensingId, String status, List<Line> lines, List<Integer> waitingLines) {

    public record Line(int lineNo, List<Lot> lots) {
    }

    public record Lot(long lotId, String lotNo, LocalDate expiryDate, BigDecimal qty) {
    }
}
