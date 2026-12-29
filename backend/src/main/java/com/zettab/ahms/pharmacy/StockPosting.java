package com.zettab.ahms.pharmacy;

import java.time.Instant;
import java.util.List;

/**
 * The stock movements of one business action, all or none.
 *
 * @param idempotencyKey covers the whole posting: a retry with the same key and lines moves nothing again
 * @param refType        the kind of document that caused it, e.g. {@code DISPENSE}
 * @param refId          that document's id
 * @param eventAt        when it happened; null means now. Set it only when uploading an offline action, never from
 *                       what a user typed: expiry is judged on this day
 */
public record StockPosting(String idempotencyKey, String refType, String refId, String userId, Instant eventAt,
                           List<StockLine> lines) {
}
