package com.zettab.ahms.treatment;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.sync.SyncSnapshot;
import java.util.List;
import org.springframework.stereotype.Component;

/** The signed-in therapist's own sessions of today and tomorrow, for recording them without a connection (AHMS-69). */
@Component
class SessionsSyncSnapshot implements SyncSnapshot {

    private final SessionService service;

    SessionsSyncSnapshot(SessionService service) {
        this.service = service;
    }

    @Override
    public String name() {
        return "therapySessions";
    }

    @Override
    public Object load(AhmsPrincipal principal) {
        return principal.holds("therapy.session.record") ? service.offlineDays(principal.userId()) : null;
    }

    @Override
    public int patientRecords(Object loaded) {
        return loaded instanceof List<?> days ? (int) days.stream().map(SessionService.OfflineDay.class::cast)
            .flatMap(day -> day.sessions().stream()).map(MySession::pid).distinct().count() : 0;
    }
}
