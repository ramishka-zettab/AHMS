package com.zettab.ahms.treatment;

/** The rules for starting a session (AHMS-69). The names are the values stored when an offline start missed one. */
enum SessionRule {
    PRE_CHECK_MISSING("preChecks", "PreCheckMissing"),
    BP_WINDOW_NOT_SET("systolic", "BpWindowNotSet"),
    BP_OUTSIDE_WINDOW("systolic", "BpOutsideWindow");

    private final String field;
    private final String code;

    SessionRule(String field, String code) {
        this.field = field;
        this.code = code;
    }

    String field() {
        return field;
    }

    String code() {
        return code;
    }
}
