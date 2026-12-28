package com.zettab.ahms.opd;

/** The token the caller sees as current, or null for none, so that a repeated request cannot skip a patient. */
public record CallNextRequest(Long currentTokenId) {
}
