package com.zettab.ahms.patient;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.sync.SyncSnapshot;
import org.springframework.stereotype.Component;

/** The registration rules a computer checks before it saves a patient offline; only for those who may register. */
@Component
class RegistrationRulesSyncSnapshot implements SyncSnapshot {

    private final PatientRegistrationService service;

    RegistrationRulesSyncSnapshot(PatientRegistrationService service) {
        this.service = service;
    }

    @Override
    public String name() {
        return "registrationRules";
    }

    @Override
    public Object load(AhmsPrincipal principal) {
        return principal.holds("patient.create") ? service.loadRules() : null;
    }
}
