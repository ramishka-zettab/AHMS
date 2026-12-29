package com.zettab.ahms.opd;

/**
 * @param ahead                patients waiting for the same doctor before this token
 * @param estimatedWaitMinutes null when no token slot length is set
 */
public record WalkInResult(QueueTicket ticket, int ahead, Integer estimatedWaitMinutes) {
}
