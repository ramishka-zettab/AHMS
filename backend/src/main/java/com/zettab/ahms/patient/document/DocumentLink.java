package com.zettab.ahms.patient.document;

import java.time.Instant;

/** A short-lived link to one document. */
public record DocumentLink(String url, Instant expiresAt) {
}
