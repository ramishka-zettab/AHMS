package com.zettab.ahms.sync;

import java.time.Instant;

/**
 * One temporary number and the permanent number that replaced it.
 *
 * @param reissuedAt when the printed documents were reissued with the permanent number, or null while they still
 *                   carry the temporary one
 */
public record TempNumberMapping(
    long id, String deviceId, String docType, String tempNumber, String permanentNumber, Instant mappedAt,
    Instant reissuedAt) {
}
