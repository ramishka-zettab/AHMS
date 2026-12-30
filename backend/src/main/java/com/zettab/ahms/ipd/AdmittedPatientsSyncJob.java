package com.zettab.ahms.ipd;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.sync.ChangeMarks;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps admitted patients in the offline window (AHMS-272). An admission counts from when it was recorded, so a stay
 * longer than the window would otherwise drop the patient while still in a bed. Marking is once a day per patient, so
 * it runs often and a missed run is made up by the next one.
 */
@Component
public class AdmittedPatientsSyncJob {

    private final JdbcTemplate jdbc;

    private final ChangeMarks changes;

    private final Clock clock;

    AdmittedPatientsSyncJob(JdbcTemplate jdbc, ChangeMarks changes, Clock clock) {
        this.jdbc = jdbc;
        this.changes = changes;
        this.clock = clock;
    }

    @Scheduled(cron = "${ahms.sync.admitted-patients-cron}")
    public void run() {
        Instant startOfDay = LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE))
            .atStartOfDay(NumberSequenceService.HOSPITAL_ZONE).toInstant();
        List<Long> patients = jdbc.queryForList("SELECT patient_id FROM ipd.admission WHERE status = 'ADMITTED'",
            Long.class);
        changes.markIfUnchangedSince("patient", patients, startOfDay);
    }
}
