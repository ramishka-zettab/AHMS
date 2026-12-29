package com.zettab.ahms.sync;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * One conflict as the API returns it. When the user may not see the record, {@code valuesHidden} is true and the
 * label and all values are null. The values and current fields are filled for a single conflict, not in the list.
 *
 * @param serverValues   the server's version when the clash happened
 * @param currentValues  the server's version now, which is what a resolution changes
 * @param currentVersion send it back as {@code serverVersion} when resolving
 */
public record ConflictView(long id, String kind, String status, String changeType, String entity, String entityId,
        String label, String deviceId, String serverDeviceId, String userId, OffsetDateTime eventAt,
        OffsetDateTime createdAt, boolean valuesHidden, Map<String, String> deviceValues,
        Map<String, String> serverValues, Map<String, String> currentValues, Long currentVersion, String resolution,
        List<String> deviceFields, String correctionRef, String resolvedBy, OffsetDateTime resolvedAt) {
}
