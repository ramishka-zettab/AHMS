package com.zettab.ahms.reports;

/** What one medicine label says (AHMS-121). Every value arrives already worded and formatted. */
public record DispenseLabel(String medicine, String dose, String when, String patient, String quantity, String batch,
        String expiry, String rxNo) {
}
