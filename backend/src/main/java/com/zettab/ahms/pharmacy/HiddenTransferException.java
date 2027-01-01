package com.zettab.ahms.pharmacy;

/**
 * A transfer that exists but is outside the caller's scope. It answers like one that does not exist (404); the
 * controller audits it as a refusal.
 */
class HiddenTransferException extends TransferNotFoundException {
}
