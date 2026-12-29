package com.zettab.ahms.pharmacy;

/** Where a transfer document is. RECEIVED, REJECTED and CANCELLED are final. */
public enum TransferStatus {
    REQUESTED,
    /** Less than requested was sent; the rest needs a new request. */
    PART_ISSUED,
    ISSUED,
    RECEIVED,
    REJECTED,
    CANCELLED
}
