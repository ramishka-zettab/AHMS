package com.zettab.ahms.sync;

import java.time.Instant;

/** One registered computer. Never carries the credential or its hash. */
public record Device(
    long id,
    String shortName,
    String department,
    boolean wardMain,
    DeviceStatus status,
    String registeredBy,
    Instant registeredAt,
    String revokedBy,
    Instant revokedAt,
    Instant lastUploadAt) {
}
