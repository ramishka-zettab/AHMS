package com.zettab.ahms.patient;

/** The privacy notice (PDPA consent) signed at registration, and who signed it. */
public record PrivacyNoticeInput(Boolean signed, String signedBy, String guardianName) {
}
