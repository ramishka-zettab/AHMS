package com.zettab.ahms.sync;

import java.util.List;

/**
 * Body of {@code POST /api/v1/sync/conflicts/{id}/resolve}.
 *
 * @param choice        {@code KEEP_SERVER}, {@code KEEP_DEVICE} or {@code MERGE} for a record; {@code CORRECTED} for
 *                      stock and money
 * @param deviceFields  for {@code MERGE}: the fields to take from the uploading computer
 * @param serverVersion for a record: the {@code currentVersion} the person decided on
 * @param correctionRef for {@code CORRECTED}: the correcting transaction
 */
public record ConflictResolution(String choice, List<String> deviceFields, Long serverVersion,
        String correctionRef) {
}
