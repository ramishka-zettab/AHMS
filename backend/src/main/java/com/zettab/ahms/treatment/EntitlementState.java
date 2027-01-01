package com.zettab.ahms.treatment;

/** Where a sold package stands today. Worked out when it is read, never stored. */
public enum EntitlementState {
    ACTIVE, NEARLY_USED, USED_UP, EXPIRED, CANCELLED
}
