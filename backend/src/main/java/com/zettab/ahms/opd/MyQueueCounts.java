package com.zettab.ahms.opd;

/**
 * The home page's figures for a doctor. No patient data.
 *
 * @param doctorId null when the account has no doctor profile
 * @param total    everyone on the doctor's day: with them, waiting, still to arrive and seen
 */
public record MyQueueCounts(Long doctorId, int total, int waiting, int seen) {
}
