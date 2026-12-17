package com.zettab.ahms.shared.error;

/** One invalid input field: its name and a message key the frontend translates. Never the rejected value. */
public record FieldIssue(String field, String messageKey) { }
