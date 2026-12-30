package com.zettab.ahms.sync;

import tools.jackson.databind.JsonNode;

/**
 * How one kind of offline change reaches the module that owns it. A module registers one handler bean per change
 * type and calls its own service, so validation, data scope and audit are the same as for an online request.
 * The sync layer has already checked {@link #requiredPermission()} and settled ordering and repeats, so a handler
 * only applies the change once.
 */
public interface SyncChangeHandler {

    /** The change type this handler owns, for example {@code patient.register}. Unique across handlers. */
    String changeType();

    /** The permission key the uploading user must hold for this kind of change. */
    String requiredPermission();

    /**
     * Whether the sync layer swaps already-mapped temporary numbers in the payload for permanent ones before
     * {@link #apply}. A handler that registers an offline record and calls {@code TempNumbers.map} with the record's own
     * temporary number returns false, so it sees that number as typed and a reused one is refused.
     */
    default boolean remapsTempNumbers() {
        return true;
    }

    /**
     * The temporary number a change of this type gives its new record, or null. When such a change is held for review,
     * later changes that use the number wait for it instead of being refused (AHMS-273). Must not throw on a malformed
     * payload.
     */
    default String ownTempNumber(JsonNode payload) {
        return null;
    }

    /**
     * Applies the change inside the caller's transaction, using {@link ChangeContext#eventAt()} and
     * {@link ChangeContext#enteredAt()} as the record's times.
     *
     * @return the id of the record created or changed, or null
     * @throws ChangeRejectedException when a module rule refuses the change; everything the handler did is rolled back.
     *     An {@code InvalidInputException} or {@code AccessDeniedException} from the module's service is treated the
     *     same way (rejected as {@code VALIDATION_FAILED} or {@code FORBIDDEN}). Any other exception is a server
     *     failure: the batch stops and the device sends the change again later
     */
    String apply(ChangeContext context);
}
