package com.zettab.ahms.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Registers the header sign-in and a movable clock for integration tests. */
@TestConfiguration(proxyBeanMethods = false)
public class TestSecurityConfig {

    @Bean
    HeaderRequestAuthenticator headerRequestAuthenticator() {
        return new HeaderRequestAuthenticator();
    }

    @Bean
    @Primary
    MutableClock testClock() {
        return new MutableClock();
    }
}
