package com.zettab.ahms.patient;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.sync.SyncRecordFeed;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Patients in the offline copy. Same rule as online reading: only a full {@code patient.view} grant sees them. */
@Component
class PatientSyncFeed implements SyncRecordFeed {

    private static final String VIEW = "patient.view";

    private final PatientRecordService service;

    private final JsonMapper json;

    PatientSyncFeed(PatientRecordService service, JsonMapper json) {
        this.service = service;
        this.json = json;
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
        // Without the age: an unchanged record is not sent again, so the computer works it out from the birth date.
        ObjectNode record = json.valueToTree(service.get(id));
        record.remove("age");
        return record;
    }
}
