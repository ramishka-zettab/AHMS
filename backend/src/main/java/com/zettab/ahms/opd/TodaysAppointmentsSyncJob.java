package com.zettab.ahms.opd;

import com.zettab.ahms.numbering.NumberSequenceService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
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

    private final Clock clock;

    TodaysAppointmentsSyncJob(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(cron = "${ahms.sync.todays-appointments-cron}")
    public void run() {
        ZonedDateTime start = LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE))
            .atStartOfDay(NumberSequenceService.HOSPITAL_ZONE);
        Timestamp from = Timestamp.from(start.toInstant());
        Timestamp to = Timestamp.from(start.plusDays(1).toInstant());
        jdbc.query("SELECT sync.mark_change('patient', due.patient_id) FROM ("
            + "SELECT DISTINCT a.patient_id FROM opd.appointment a "
            + "JOIN sync.change_mark m ON m.entity = 'patient' AND m.entity_id = a.patient_id "
            + "WHERE a.starts_at >= ? AND a.starts_at < ? AND a.status <> 'CANCELLED' AND m.changed_at < ? "
            + "ORDER BY a.patient_id) due", rs -> {
            }, from, to, from);
    }
}
