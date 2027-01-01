package com.zettab.ahms.treatment;

/** The states of a therapy session (C24). The names are the values stored in the database, which guards the changes. */
public enum SessionStatus {
    SCHEDULED, IN_PROGRESS, DONE, PARTIAL, SKIPPED, CANCELLED, NO_SHOW
}
