package com.zettab.ahms.sync;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * An open held change without its content. Its names and type come from whoever sealed it, which is not verified.
 *
 * @param related        ids of the other open rows with the same number or key on this computer: at most one of them
 *                       can be applied
 * @param alreadySettled its number or key is settled, so it can only be refused
 * @param mayDecide      false for the sender and the author, who may neither open nor decide it
 * @param authorName     null when the id is no account's
 */
public record HeldView(long id, String deviceId, long seq, String changeType, String authorId, String authorName,
        String senderId, String senderName, OffsetDateTime eventAt, OffsetDateTime enteredAt,
        OffsetDateTime receivedAt, List<Long> related, boolean alreadySettled, boolean mayDecide) {
}
