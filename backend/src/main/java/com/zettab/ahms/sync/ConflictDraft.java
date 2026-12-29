package com.zettab.ahms.sync;

import java.util.Map;

/**
 * A clash as the owning module found it. The values are what a person compares, field name to text (null for empty),
 * with the same field names on both sides.
 *
 * @param entity        the name a {@link SyncConflictHandler} owns, for example {@code patient}
 * @param baseVersion   the version the device changed, or null when the record has none
 * @param serverVersion the version on the server now, or null
 */
public record ConflictDraft(ConflictKind kind, String entity, String entityId, Long baseVersion, Long serverVersion,
        Map<String, String> deviceValues, Map<String, String> serverValues) {
}
