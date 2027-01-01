package com.zettab.ahms.prescription;

import java.math.BigDecimal;
import java.util.List;

/** A prescription locked for the transaction that dispenses from it (AHMS-121). */
public record DispensablePrescription(long id, String rxNo, long patientId, long visitId, String status,
        List<Line> lines) {

    /**
     * {@code qty} is in {@code unit}, the medicine's dispensed unit when the prescription was saved;
     * {@code baseQty} is the same amount in the unit stock is kept in.
     */
    public record Line(int lineNo, long itemId, BigDecimal qty, String unit, BigDecimal baseQty) {
    }
}
