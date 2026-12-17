package com.zettab.ahms.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Skips database tests, with a clear reason, when there is neither Docker nor an external test database. */
public class DatabaseAvailableCondition implements ExecutionCondition {

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        String ci = System.getenv("CI");
        return decide(TestDatabase.isExternal(), TestDatabase.isDockerAvailable(), ci != null && !ci.isBlank());
    }

    /** On a developer machine a missing database means skip; on CI it means fail, so a broken setup is never green. */
    static ConditionEvaluationResult decide(boolean external, boolean dockerAvailable, boolean ci) {
        if (external || dockerAvailable) {
            return ConditionEvaluationResult.enabled("A test database is available");
        }
        String reason = "No Docker and no " + TestDatabase.ENV_URL + ": integration tests cannot run";
        if (ci) {
            throw new IllegalStateException(reason + " (CI is set, so this fails instead of skipping)");
        }
        return ConditionEvaluationResult.disabled(reason + ", skipped");
    }
}
