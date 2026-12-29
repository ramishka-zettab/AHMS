package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * How the conflicts of one kind of record are shown and settled. The module that owns the record registers one bean
 * per entity name. One entity name covers one data scope: records that different people may see (for example the two
 * stores) need different names.
 */
public interface SyncConflictHandler {

    /** The {@link ConflictDraft#entity()} this handler owns. Unique across handlers. */
    String entity();

    /** Whether the user may see these records, and so the values of their conflicts. */
    boolean canView(AhmsPrincipal principal);

    /** The record as it is on the server now. Empty for stock and money, which are not compared field by field. */
    default Optional<Current> current(String entityId) {
        return Optional.empty();
    }

    /**
     * Record conflicts only: writes {@code values} through the module's own service, which checks permission and
     * input, only if the record is still at {@code expectedVersion}.
     *
     * @param changed the fields taken from the device
     * @throws org.springframework.web.server.ResponseStatusException 409 when the record changed meanwhile
     */
    default void apply(String entityId, Map<String, String> values, List<String> changed, long expectedVersion,
            AhmsPrincipal principal, String ipAddress) {
        throw new UnsupportedOperationException(entity() + " is not merged field by field");
    }

    /**
     * Stock and money conflicts only: checks that {@code reference} names a transaction that corrects this conflict.
     * Two clashes on one record are told apart by {@link Clash#id()}; a module that allows one correction per clash
     * refuses a reference it already accepted.
     *
     * @throws com.zettab.ahms.shared.error.InvalidInputException when it does not
     */
    default void verifyCorrection(Clash clash, String reference, AhmsPrincipal principal) {
        throw new UnsupportedOperationException(entity() + " is not corrected by a transaction");
    }

    /** The stored clash, as a correction is checked against it. */
    record Clash(long id, String entityId, OffsetDateTime createdAt, Map<String, String> deviceValues,
            Map<String, String> serverValues) {
    }

    /**
     * @param version the record's version now
     * @param label   how to name the record to a person
     * @param values  its fields now, named as in {@link ConflictDraft}
     */
    record Current(long version, String label, Map<String, String> values) {
    }
}
