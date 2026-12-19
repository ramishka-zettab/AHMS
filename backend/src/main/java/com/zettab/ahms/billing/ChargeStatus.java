package com.zettab.ahms.billing;

/** Where a charge is in billing. Only UNBILLED can move on: to INVOICED (invoicing) or REVERSED. */
public enum ChargeStatus {
    UNBILLED, INVOICED, REVERSED
}
