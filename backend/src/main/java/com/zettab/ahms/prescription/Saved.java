package com.zettab.ahms.prescription;

/** What the pharmacist gets back after saving: {@code paperNo} is null when the paper has no printed number. */
public record Saved(long id, String rxNo, String paperNo) {
}
