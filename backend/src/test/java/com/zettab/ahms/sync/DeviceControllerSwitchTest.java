package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The device API exists only when the property turns it on, until sign-in exists. */
class DeviceControllerSwitchTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(DeviceController.class)
        .withBean(DeviceService.class, () -> mock(DeviceService.class));

    @Test
    void controllerIsAbsentWhenThePropertyIsMissing() {
        runner.run(context -> assertThat(context).doesNotHaveBean(DeviceController.class));
    }

    @Test
    void controllerIsAbsentWhenThePropertyIsFalse() {
        runner.withPropertyValues("ahms.sync.device.api.enabled=false")
            .run(context -> assertThat(context).doesNotHaveBean(DeviceController.class));
    }

    @Test
    void controllerExistsWhenThePropertyIsTrue() {
        runner.withPropertyValues("ahms.sync.device.api.enabled=true")
            .run(context -> assertThat(context).hasSingleBean(DeviceController.class));
    }
}
