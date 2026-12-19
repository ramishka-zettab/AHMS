package com.zettab.ahms.audit;

/** What {@link AuditService#record} returns: the new row's id and its chain hash. */
public record AuditRecord(long id, String hash) {
}
