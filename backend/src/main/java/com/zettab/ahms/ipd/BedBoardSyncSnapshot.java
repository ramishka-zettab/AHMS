package com.zettab.ahms.ipd;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.sync.SyncSnapshot;
import org.springframework.stereotype.Component;

/** The bed board as the user may see it, for reading it without a connection (AHMS-79). */
@Component
class BedBoardSyncSnapshot implements SyncSnapshot {

    private final BedBoardService service;

    BedBoardSyncSnapshot(BedBoardService service) {
        this.service = service;
    }

    @Override
    public String name() {
        return "bedBoard";
    }

    @Override
    public Object load(AhmsPrincipal principal) {
        return principal.holds(BedBoardService.KEY) ? service.kept(principal) : null;
    }

    @Override
    public int patientRecords(Object loaded) {
        return loaded instanceof BedBoard board ? (int) board.wards().stream().flatMap(ward -> ward.beds().stream())
            .filter(bed -> bed.patient() != null).count() : 0;
    }
}
