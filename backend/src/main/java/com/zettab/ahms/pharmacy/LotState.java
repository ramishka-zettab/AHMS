package com.zettab.ahms.pharmacy;

/** What may be done with a lot. "Expired" is not a state: it follows from the expiry date. */
public enum LotState {
    QUARANTINE, AVAILABLE, BLOCKED, REJECTED
}
