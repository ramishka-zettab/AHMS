package com.zettab.ahms.sync;

/**
 * A check that runs after an uploaded change was applied, for example the duplicate-patient check (AHMS-56) after an
 * offline registration. A module registers one bean of this type.
 * <p>
 * It runs after the change has committed, once per applied change (not for a repeat of a settled one). It cannot undo
 * the change and cannot fail the upload: an exception is logged by class name and the next check and change go on.
 * A check that finds a problem records it in its own module, for example a task for a person to review.
 */
public interface PostUploadCheck {

    void afterApplied(AppliedChange change);

    /**
     * @param deviceId   the device that sent the change
     * @param changeType the change type, for example {@code patient.register}
     * @param entityId   the id the handler returned, or null
     * @param userId     the user who uploaded it
     */
    record AppliedChange(String deviceId, String changeType, String entityId, String userId) {
    }
}
