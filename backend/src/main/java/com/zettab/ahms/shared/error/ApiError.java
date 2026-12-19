package com.zettab.ahms.shared.error;

import java.util.List;

/**
 * The single error shape of the API: a stable code, a message key (the frontend translates it),
 * per-field problems for validation errors, and a trace id support can search the logs for.
 */
public record ApiError(String code, String messageKey, List<FieldIssue> fieldErrors, String traceId) {

    public ApiError {
        fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
    }
}
