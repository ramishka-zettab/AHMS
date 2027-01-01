package com.zettab.ahms.ipd;

import com.zettab.ahms.billing.PayerType;
import java.util.List;
import java.util.UUID;

/** A ward with its rooms and beds, in use or not. */
public record WardView(long id, String code, String name, PayerType wardType, String sexCode, boolean active,
        long version, List<Room> rooms) {

    public record Room(long id, String roomNo, boolean airConditioned, boolean active, long version, List<Bed> beds) {
    }

    /**
     * @param reason why it is reserved or blocked
     * @param mark   names this state; a change of the bed says it
     */
    public record Bed(long id, String bedNo, BedState state, String reason, UUID mark, boolean active, long version) {
    }
}
