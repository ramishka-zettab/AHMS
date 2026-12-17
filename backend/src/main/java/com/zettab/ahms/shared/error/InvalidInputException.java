package com.zettab.ahms.shared.error;

import java.util.List;

/** Thrown when a client sent bad input. Becomes a 400 VALIDATION_FAILED. The message never contains the input. */
public class InvalidInputException extends RuntimeException {

    private final List<FieldIssue> issues;

    public InvalidInputException(List<FieldIssue> issues) {
        super("Invalid input");
        this.issues = List.copyOf(issues);
    }

    public List<FieldIssue> issues() {
        return issues;
    }
}
