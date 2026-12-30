package com.zettab.ahms.prescription;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.sync.SyncSnapshot;
import org.springframework.stereotype.Component;

/** What a computer needs to type a prescription offline; only for a full {@code prescription.enter} grant. */
@Component
class PrescriptionEntrySnapshot implements SyncSnapshot {

    private final PrescriptionService service;

    PrescriptionEntrySnapshot(PrescriptionService service) {
        this.service = service;
    }

    @Override
    public String name() {
        return "prescriptionEntry";
    }

    @Override
    public Object load(AhmsPrincipal principal) {
        return principal.holds(PrescriptionController.ENTER) && !principal.isLimited(PrescriptionController.ENTER)
            ? service.entryData() : null;
    }

    @Override
    public int patientRecords(Object loaded) {
        return loaded instanceof EntryData data
            ? (int) data.visits().stream().map(EntryData.Visit::pid).distinct().count() : 0;
    }
}
