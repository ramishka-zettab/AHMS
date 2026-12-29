package com.zettab.ahms.audit;

import java.time.Clock;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes the print log (AHMS-146). Call it in the transaction that writes the audit row, so both stay or neither. */
@Service
public class PrintLogService {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    PrintLogService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(PrintLogEntry e) {
        jdbc.update("INSERT INTO audit.print_log (audit_event_id, at, user_id, document_code, output, language, "
                + "from_date, to_date, row_count) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            e.auditEventId(), clock.instant().atOffset(ZoneOffset.UTC), e.userId(), e.documentCode(), e.output(),
            e.language(), e.from(), e.to(), e.rowCount());
    }
}
