package com.zettab.ahms.patient;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.sync.SyncRecordFeed;
import org.springframework.stereotype.Component;

/** Patients in the offline copy. Same rule as online reading: only a full {@code patient.view} grant sees them. */
@Component
class PatientSyncFeed implements SyncRecordFeed {

    private static final String VIEW = "patient.view";

    private final PatientRecordService service;

    PatientSyncFeed(PatientRecordService service) {
        this.service = service;
    }

    @Override
    public String entity() {
        return "patient";
    }

    @Override
    public boolean visibleTo(AhmsPrincipal principal) {
        return principal.holds(VIEW) && !principal.isLimited(VIEW);
    }

    @Override
    public Object load(long id) {
        return service.get(id);
    }
}
