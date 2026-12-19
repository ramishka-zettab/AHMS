package com.zettab.ahms.audit;

import java.util.Map;

/**
 * What a module tells the audit log. The log adds the time, the chain hashes and the id.
 *
 * @param userId     who acted (required)
 * @param deviceId   the device the action came from, or null
 * @param ipAddress  the caller's address, or null
 * @param action     what happened, e.g. {@code PATIENT_RECORD_VIEWED} (required)
 * @param entity     the kind of record touched, e.g. {@code patient} (required)
 * @param entityId   the id of that record, or null
 * @param beforeHash hash of the record before the change (64 lowercase hex), or null
 * @param afterHash  hash of the record after the change (64 lowercase hex), or null
 * @param details    extra context, or null. References only (ids, codes): never names, contact data, clinical
 *                   text or any other personal data, because audit rows can never be changed or deleted.
 */
public record AuditEvent(
    String userId,
    String deviceId,
    String ipAddress,
    String action,
    String entity,
    String entityId,
    String beforeHash,
    String afterHash,
    Map<String, String> details) {
}
