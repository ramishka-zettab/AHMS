package com.zettab.ahms.opd;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.sync.ChangeMarks;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Puts today's appointment patients into the offline window (AHMS-272). A booking counts from when it was made, so one
 * made longer ago than the window would otherwise leave the patient out on the day. Marking is once a day per patient,
 * so it runs often and a missed run is made up by the next one.
 */
@Component
public class TodaysAppointmentsSyncJob {

    private final JdbcTemplate jdbc;

    private final ChangeMarks changes;

    private final Clock clock;

    TodaysAppointmentsSyncJob(JdbcTemplate jdbc, ChangeMarks changes, Clock clock) {
        this.jdbc = jdbc;
        this.changes = changes;
        this.clock = clock;
    }

    @Scheduled(cron = "${ahms.sync.todays-appointments-cron}")
    public void run() {
        ZonedDateTime start = LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE))
            .atStartOfDay(NumberSequenceService.HOSPITAL_ZONE);
        List<Long> patients = jdbc.queryForList("SELECT DISTINCT patient_id FROM opd.appointment "
            + "WHERE starts_at >= ? AND starts_at < ? AND status <> 'CANCELLED'", Long.class,
            Timestamp.from(start.toInstant()), Timestamp.from(start.plusDays(1).toInstant()));
        changes.markIfUnchangedSince("patient", patients, start.toInstant());
    }
}
