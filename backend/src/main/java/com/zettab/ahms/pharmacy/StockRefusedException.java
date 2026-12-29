package com.zettab.ahms.pharmacy;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A well-formed movement that the state of the stock does not allow. Callers act on {@link #reason()}. */
@ResponseStatus(HttpStatus.CONFLICT)
public class StockRefusedException extends RuntimeException {

    public enum Reason {
        /** Not enough on hand in the lot. */
        INSUFFICIENT,
        /** The lot had expired on the day of the movement. */
        EXPIRED,
        /** The lot is in quarantine, blocked or rejected. */
        NOT_AVAILABLE,
        /** The lot number exists with another expiry date, or with a state the goods may not join. */
        LOT_MISMATCH,
        /** The idempotency key was already used for different movements. */
        KEY_REUSED,
        /** A reversal cannot itself be reversed. */
        NOT_REVERSIBLE,
        /** The lot has movements that are not reversed, so it cannot be retired. */
        LOT_IN_USE
    }

    private final Reason reason;

    StockRefusedException(Reason reason) {
        super("Stock movement refused: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
