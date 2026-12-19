package com.zettab.ahms.sync;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Stand-in until the device registry (AHMS-155) is merged: it knows no devices, so it accepts every well-formed
 * id. Uploads are still limited to signed-in users and to the permissions of each change. Remove with AHMS-155.
 */
@Configuration
class DefaultDeviceRegistry {

    @Bean
    @ConditionalOnMissingBean(DeviceRegistry.class)
    DeviceRegistry acceptAnyDevice() {
        return deviceId -> true;
    }
}
