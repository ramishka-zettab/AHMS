package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The viewer API has no permission check yet, so it must exist only when the property turns it on. */
class AuditLogControllerSwitchTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(AuditLogController.class)
        .withBean(AuditLogQueryService.class, () -> mock(AuditLogQueryService.class))
        .withBean(AuditChainVerifier.class, () -> mock(AuditChainVerifier.class));

    @Test
    void controllerIsAbsentWhenThePropertyIsMissing() {
        runner.run(context -> assertThat(context).doesNotHaveBean(AuditLogController.class));
    }

    @Test
    void controllerIsAbsentWhenThePropertyIsFalse() {
        runner.withPropertyValues("ahms.audit.viewer-api.enabled=false")
            .run(context -> assertThat(context).doesNotHaveBean(AuditLogController.class));
    }

    @Test
    void controllerExistsWhenThePropertyIsTrue() {
        runner.withPropertyValues("ahms.audit.viewer-api.enabled=true")
            .run(context -> assertThat(context).hasSingleBean(AuditLogController.class));
    }
}
