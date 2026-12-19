package com.zettab.ahms.audit;

import java.time.Instant;

/**
 * One audit row as shown to a viewer (list, detail and CSV share this shape).
 *
 * @param details the stored JSON text, or null
 */
public record AuditLogEntry(
    long id,
    Instant at,
    String userId,
    String deviceId,
    String ipAddress,
    String action,
    String entity,
    String entityId,
    String beforeHash,
    String afterHash,
    String details) {
}
