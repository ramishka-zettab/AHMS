package com.zettab.ahms.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the chain check on the schedule in {@code ahms.audit.verify-cron}. */
@Component
public class AuditChainVerificationJob {

    private static final Logger LOG = LoggerFactory.getLogger(AuditChainVerificationJob.class);

    private final AuditChainVerifier verifier;

    AuditChainVerificationJob(AuditChainVerifier verifier) {
        this.verifier = verifier;
    }

    @Scheduled(cron = "${ahms.audit.verify-cron}")
    public AuditChainResult run() {
        AuditChainResult result = verifier.verify();
        if (result.intact()) {
            LOG.info("Audit chain intact: {} rows checked", result.rowsChecked());
        } else {
            LOG.error("Audit chain BROKEN at row id {}", result.firstBrokenId());
        }
        return result;
    }
}
