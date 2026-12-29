package com.zettab.ahms.opd;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.sync.SyncSnapshot;
import org.springframework.stereotype.Component;

/** The doctors a computer needs to take a walk-in offline; only for those who may take one. */
@Component
class DoctorsSyncSnapshot implements SyncSnapshot {

    private final WalkInService service;

    DoctorsSyncSnapshot(WalkInService service) {
        this.service = service;
    }

    @Override
    public String name() {
        return "opdDoctors";
    }

    @Override
    public Object load(AhmsPrincipal principal) {
        return principal.holds("appointment.manage") ? service.offlineDoctors() : null;
    }
}
