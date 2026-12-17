package com.zettab.ahms.shared.error;

/** One invalid input field: its name and a message key the frontend translates. Never the rejected value. */
public record FieldIssue(String field, String messageKey) {

    static final String KEY_PREFIX = "validation.";
    static final String GENERIC_KEY = KEY_PREFIX + "invalid";

    /** The key for a constraint code such as "NotBlank" or "Min"; a missing code gives the generic key. */
    public static FieldIssue of(String field, String constraintCode) {
        boolean known = constraintCode != null && !constraintCode.isBlank();
        return new FieldIssue(field, known ? KEY_PREFIX + constraintCode : GENERIC_KEY);
    }
}
