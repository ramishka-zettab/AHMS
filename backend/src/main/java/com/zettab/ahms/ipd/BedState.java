package com.zettab.ahms.ipd;

import java.util.Map;
import java.util.Set;

/** Where a bed stands. Only an allocation makes it occupied, and only the end of one leaves that state. */
public enum BedState {
    FREE, RESERVED, OCCUPIED, CLEANING, BLOCKED;

    private static final Map<BedState, Set<BedState>> BY_HAND = Map.of(
        FREE, Set.of(RESERVED, BLOCKED),
        RESERVED, Set.of(FREE, BLOCKED),
        CLEANING, Set.of(FREE, BLOCKED),
        BLOCKED, Set.of(FREE),
        OCCUPIED, Set.of());

    /** Whether a person may make this change; the same list as {@code bed_state_change_step}. */
    boolean mayBecome(BedState next) {
        return BY_HAND.get(this).contains(next);
    }

    /** Reserving, blocking and unblocking say why. */
    boolean needsReasonFor(BedState next) {
        return next != FREE || this == BLOCKED;
    }
}
