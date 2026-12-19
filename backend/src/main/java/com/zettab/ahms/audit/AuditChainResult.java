package com.zettab.ahms.audit;

/**
 * Outcome of a chain check.
 *
 * @param intact        true when every row hashes correctly and links to the one before
 * @param rowsChecked   rows read before the check ended
 * @param firstBrokenId id of the first row that failed, or null when the chain is intact
 */
public record AuditChainResult(boolean intact, long rowsChecked, Long firstBrokenId) {
}
