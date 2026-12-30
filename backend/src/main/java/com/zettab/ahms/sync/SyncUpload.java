package com.zettab.ahms.sync;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** Request and response bodies of {@code POST /api/v1/sync/upload}. */
public final class SyncUpload {

    private SyncUpload() { }

    /**
     * @param deviceId the device the batch comes from
     * @param changes  the changes in the order the device made them
     */
    public record Request(String deviceId, List<Change> changes) { }

    /**
     * @param seq            the device's running number for this change, starting at 1 and never reused
     * @param previousSeq    the number of the same user's previous change on this device, 0 for none. Null when the
     *                       device does not send it: the change is then ordered after every change of the device
     * @param idempotencyKey a unique key the device made up for this change; sending it again changes nothing
     * @param type           the change type a handler owns
     * @param eventAt        when it happened on the device, as ISO-8601 text; any value that cannot be read as a
     *                       time (unreadable text, a number, an object, an array) refuses this change only
     *                       (INVALID_TIME). Kept as JSON so such a value never fails the whole request.
     * @param enteredAt      when the user entered it on the device, same rule as {@code eventAt}
     * @param payload        the change body
     * @param enteredBy      the id of the user who entered it. Anyone else may upload it only as a sealed copy
     * @param sealed         the entry as a copy only the server can open, or null. When the sender is not the author, or
     *                       no {@code payload} is sent, the change is held for review and type, times, payload and
     *                       previousSeq are read from the copy, never from the fields above (AHMS-273)
     */
    public record Change(
        Long seq, String idempotencyKey, String type, JsonNode eventAt, JsonNode enteredAt, JsonNode payload,
        String enteredBy, Long previousSeq, SealedCopy sealed) { }

    public enum Status {
        /** Applied now. */
        APPLIED,
        /** A module rule refused it. Final: sending it again gives the same answer. */
        REJECTED,
        /** Not tried: an earlier change stopped the batch or a number is missing. Send it again later. */
        NOT_PROCESSED,
        /** Kept, sealed, until an administrator decides or the author uploads it. Not final. */
        HELD,
        /** The server failed while applying it. Send it again later. */
        ERROR
    }

    /**
     * @param seq      the change's running number
     * @param status   what happened
     * @param code     the reason for a rejection or a stop, or null
     * @param entityId the id of the record created or changed, or null
     * @param replayed true when the server had already settled this change and this is the stored answer
     */
    public record Result(long seq, Status status, String code, String entityId, boolean replayed) { }

    /**
     * @param deviceId the device
     * @param ackedSeq every change up to this number is settled on the server; resume from the next one
     * @param results  one result per change sent, in the order sent
     */
    public record Response(String deviceId, long ackedSeq, List<Result> results) { }
}
