package com.zettab.ahms.pharmacy;

/**
 * Why stock moved. The names are the ones the ledger accepts. "Usable" means the lot is AVAILABLE and not expired:
 * the types that take stock into use refuse any other lot, with no override. Expired or blocked stock can still
 * leave by write-off, supplier return or count.
 */
public enum MovementType {

    /** Goods received from a supplier or Head Office. Comes in, may carry a cost. */
    RECEIPT(Direction.IN, false, true),
    /** Sent to another stock location. Goes out, usable lots only. */
    TRANSFER_OUT(Direction.OUT, true, false),
    /** Arrived from another stock location. Comes in, carries the sender's cost. */
    TRANSFER_IN(Direction.IN, false, true),
    /** Given to a patient against a prescription. Goes out, usable lots only. */
    DISPENSE(Direction.OUT, true, false),
    /** Sold over the counter. Goes out, usable lots only. */
    SALE(Direction.OUT, true, false),
    /** Brought back by a patient. Comes in; the caller checks that it may be taken back. */
    PATIENT_RETURN(Direction.IN, false, false),
    /** Sent back to a supplier or Head Office; the document reference says which. Goes out. */
    SUPPLIER_RETURN(Direction.OUT, false, false),
    /** Destroyed or lost. Goes out. */
    WRITE_OFF(Direction.OUT, false, false),
    /** Difference found by a stock count. Either way. */
    COUNT_ADJUSTMENT(Direction.EITHER, false, false),
    /** Used as an ingredient of a production batch. Goes out, usable lots only. */
    PRODUCTION_CONSUME(Direction.OUT, true, false),
    /** Finished goods of a production batch. Comes in, carries the batch cost. */
    PRODUCTION_PRODUCE(Direction.IN, false, true),
    /** Recorded as given on the inpatient medication chart. Goes out, usable lots only. */
    MAR_USE(Direction.OUT, true, false),
    /** Issued to a ward. Either way; taking stock out needs a usable lot. */
    WARD_ISSUE(Direction.EITHER, true, false),
    /** Returned by a ward. Either way; taking stock out needs a usable lot. */
    WARD_RETURN(Direction.EITHER, true, false);

    private enum Direction { IN, OUT, EITHER }

    private final Direction direction;
    private final boolean usableWhenTaken;
    private final boolean takesCost;

    MovementType(Direction direction, boolean usableWhenTaken, boolean takesCost) {
        this.direction = direction;
        this.usableWhenTaken = usableWhenTaken;
        this.takesCost = takesCost;
    }

    /** Whether a quantity with this sign (from {@code signum()}) makes sense for the type. */
    boolean allows(int signum) {
        return switch (direction) {
            case IN -> signum > 0;
            case OUT -> signum < 0;
            case EITHER -> signum != 0;
        };
    }

    boolean usableWhenTaken() {
        return usableWhenTaken;
    }

    boolean takesCost() {
        return takesCost;
    }
}
