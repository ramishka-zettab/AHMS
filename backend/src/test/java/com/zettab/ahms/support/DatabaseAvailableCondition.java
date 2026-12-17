package com.zettab.ahms.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Skips database tests, with a clear reason, when there is neither Docker nor an external test database. */
public class DatabaseAvailableCondition implements ExecutionCondition {

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if (TestDatabase.isExternal() || TestDatabase.isDockerAvailable()) {
            return ConditionEvaluationResult.enabled("A test database is available");
        }
        return ConditionEvaluationResult.disabled(
            "No Docker and no " + TestDatabase.ENV_URL + ": integration tests skipped");
    }
}
