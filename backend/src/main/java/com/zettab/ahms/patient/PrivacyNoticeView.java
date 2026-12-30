package com.zettab.ahms.patient;

/**
 * One version of the privacy notice.
 *
 * @param approved false while the wording is a draft the hospital has not approved
 */
public record PrivacyNoticeView(int version, boolean approved, Text text) {

    public record Text(String en, String si, String ta) {
    }
}
