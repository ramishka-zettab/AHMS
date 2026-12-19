package com.zettab.ahms.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Registers the header sign-in for integration tests. */
@TestConfiguration(proxyBeanMethods = false)
public class TestSecurityConfig {

    @Bean
    HeaderRequestAuthenticator headerRequestAuthenticator() {
        return new HeaderRequestAuthenticator();
    }
}
