package com.zettab.ahms.prescription;

import java.math.BigDecimal;
import java.util.List;

/** A waiting prescription, locked for the transaction that dispenses from it (AHMS-121). */
public record DispensablePrescription(long id, String rxNo, long patientId, long visitId, List<Line> lines) {

    /** {@code qty} is in {@code unit}, the medicine's dispensed unit when the prescription was saved. */
    public record Line(int lineNo, long itemId, BigDecimal qty, String unit) {
    }
}
