package com.zettab.ahms.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

/** The storage server needs Docker: without it the test is skipped on a developer machine and fails on CI. */
public class StorageAvailableCondition implements ExecutionCondition {

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if (TestDatabase.isDockerAvailable()) {
            return ConditionEvaluationResult.enabled("Docker is available");
        }
        String ci = System.getenv("CI");
        String reason = "No Docker: storage tests cannot run";
        if (ci != null && !ci.isBlank()) {
            throw new IllegalStateException(reason + " (CI is set, so this fails instead of skipping)");
        }
        return ConditionEvaluationResult.disabled(reason + ", skipped");
    }
}
