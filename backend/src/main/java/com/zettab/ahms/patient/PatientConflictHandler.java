package com.zettab.ahms.patient;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.sync.SyncConflictHandler;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** Shows and settles a clash between two edits of one patient. */
@Component
class PatientConflictHandler implements SyncConflictHandler {

    static final String ENTITY = "patient";

    private final PatientRecordService service;

    PatientConflictHandler(PatientRecordService service) {
        this.service = service;
    }

    @Override
    public String entity() {
        return ENTITY;
    }

    @Override
    public boolean canView(AhmsPrincipal principal) {
        return principal.holds("patient.view") && !principal.isLimited("patient.view");
    }

    @Override
    public Optional<Current> current(String entityId) {
        PatientDetails p = service.get(Long.parseLong(entityId));
        String name = p.lastName() == null ? p.firstName() : p.firstName() + " " + p.lastName();
        return Optional.of(new Current(p.version(), p.pid() + " " + name, PatientFields.of(p)));
    }

    @Override
    public void apply(String entityId, Map<String, String> values, List<String> changed, long expectedVersion,
            AhmsPrincipal principal, String ipAddress) {
        PatientRecordController.requireAllPatients(principal);
        if (!principal.holds("patient.create")) {
            throw new AccessDeniedException("changing a patient needs patient.create");
        }
        service.update(Long.parseLong(entityId), PatientFields.toRequest(values, expectedVersion),
            principal.userId(), ipAddress);
    }
}
