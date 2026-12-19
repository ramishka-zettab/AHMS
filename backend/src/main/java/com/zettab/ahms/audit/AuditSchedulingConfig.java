package com.zettab.ahms.audit;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on {@code @Scheduled} for the audit chain check. */
@Configuration
@EnableScheduling
class AuditSchedulingConfig {
}
