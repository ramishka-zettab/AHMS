package com.zettab.ahms.sync;

/**
 * What came of approving or refusing a held change.
 *
 * @param status   {@code APPROVED}, {@code REFUSED}, or {@code OPEN} when nothing was done
 * @param code     why the row stays open, or the clash it was settled as; else null
 * @param entityId the record the approval created or changed, or null
 */
public record HeldDecision(long id, String status, String code, String entityId) {

    static HeldDecision open(long id, String code) {
        return new HeldDecision(id, HeldChanges.OPEN, code, null);
    }
}
