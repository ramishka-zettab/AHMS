package com.zettab.ahms.prescription;

import java.math.BigDecimal;
import java.util.List;

/** One prescription with its lines. {@code errorReason} is set only when it was entered in error. */
public record PrescriptionView(QueuedPrescription header, String status, String errorReason, List<Line> lines) {

    /** @param unit the dispensed unit's code when the prescription was saved */
    public record Line(int lineNo, long itemId, String code, String nameEn, String nameSi, String nameTa, String dose,
            String frequencyCode, String whenCode, String route, int days, BigDecimal qty, String unit) {
    }
}
