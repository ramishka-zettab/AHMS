package com.zettab.ahms.numbering;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Issues every readable number (patient, invoice, receipt, queue token, ...) so no two documents share one.
 * <p>
 * {@link #next} runs one statement that takes the row lock of the document type, on a connection from a small pool
 * of its own, so it commits at once: concurrent callers queue up for a moment, each gets a different value, and the
 * number stays used even if the caller's transaction rolls back (a gap is possible, a repeat is not). The separate
 * pool matters: a caller inside a transaction already holds a connection of the main pool, and asking the same pool for
 * a second one would stall every caller once the pool is used up. The reset rule (never, each year, each day) is applied in the same SQL
 * statement, using the hospital's calendar (Asia/Colombo). A clock that moves backwards never restarts a period.
 * Changing a format only affects numbers issued afterwards: callers store the number text, nothing recomputes it.
 */
@Service
public class NumberSequenceService {

    /** The hospital's calendar: "daily" and "yearly" mean its days and years, not UTC's. */
    public static final ZoneId HOSPITAL_ZONE = ZoneId.of("Asia/Colombo");

    // Period start of the row's reset rule for today: the year's first day, today, or null for NEVER.
    private static final String PERIOD = "(CASE s.reset WHEN 'YEARLY' THEN date_trunc('year', t.today)::date "
        + "WHEN 'DAILY' THEN t.today END)";
    private static final String ISSUE_SQL = "UPDATE core.number_sequence s SET "
        + "last_value = CASE WHEN s.reset = 'NEVER' THEN s.last_value + 1 "
        + "WHEN s.last_reset IS NULL OR s.last_reset < " + PERIOD + " THEN 1 ELSE s.last_value + 1 END, "
        + "last_reset = CASE WHEN s.reset = 'NEVER' THEN NULL ELSE GREATEST(s.last_reset, " + PERIOD + ") END, "
        + "updated_at = now() FROM (SELECT ?::date AS today) t WHERE s.doc_type = ? "
        + "RETURNING s.last_value, s.format, s.reset, s.last_reset";

    /** Allocation never waits for anything but a row lock held for a moment, so a few connections serve everyone. */
    private static final int ALLOCATION_POOL_SIZE = 4;

    private final JdbcTemplate jdbc;
    private final HikariDataSource allocationPool;
    private final JdbcTemplate allocation;
    private final AuditService audit;
    private final Clock clock;

    NumberSequenceService(JdbcTemplate jdbc, AuditService audit, Clock clock,
            @Value("${spring.datasource.url}") String url, @Value("${spring.datasource.username}") String user,
            @Value("${spring.datasource.password}") String password) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        HikariDataSource pool = new HikariDataSource();
        pool.setPoolName("ahms-number-allocation");
        pool.setJdbcUrl(url);
        pool.setUsername(user);
        pool.setPassword(password);
        pool.setMaximumPoolSize(ALLOCATION_POOL_SIZE);
        pool.setMinimumIdle(1);
        pool.setAutoCommit(true); // the single UPDATE commits by itself
        this.allocationPool = pool;
        this.allocation = new JdbcTemplate(pool);
    }

    @PreDestroy
    void close() {
        allocationPool.close();
    }

    /** The next number for a document type whose format has no {@code {DEVICE}} token. */
    public String next(String docType) {
        return next(docType, null);
    }

    /** The next number; {@code deviceShortName} fills {@code {DEVICE}} (and is ignored when the format has none). */
    public String next(String docType, String deviceShortName) {
        return next(docType, deviceShortName, today());
    }

    String next(String docType, String deviceShortName, LocalDate today) {
        Issued issued = allocation.query(ISSUE_SQL, rs -> {
            if (!rs.next()) {
                throw new IllegalArgumentException("Unknown document type " + docType);
            }
            java.sql.Date lastReset = rs.getDate("last_reset");
            return new Issued(rs.getLong("last_value"), rs.getString("format"),
                ResetRule.valueOf(rs.getString("reset")), lastReset == null ? null : lastReset.toLocalDate());
        }, today, docType);
        int year = issued.reset() == ResetRule.YEARLY && issued.lastReset() != null ? issued.lastReset().getYear()
            : today.getYear();
        return NumberFormat.parse(issued.format(), issued.reset()).render(issued.value(), year, deviceShortName);
    }

    /** Every document type with its format and what its next number would look like (nothing is consumed). */
    public List<NumberSequenceInfo> list() {
        return jdbc.query("SELECT doc_type FROM core.number_sequence ORDER BY doc_type", (rs, i) -> rs.getString(1))
            .stream().map(this::info).toList();
    }

    @Transactional
    public NumberSequenceInfo changeFormat(String docType, String newFormat, String actor, String ip) {
        Row row = row(docType);
        NumberFormat parsed = NumberFormat.parse(newFormat, row.reset());
        jdbc.update("UPDATE core.number_sequence SET format = ?, updated_at = now() WHERE doc_type = ?",
            parsed.pattern(), docType);
        audit.record(new AuditEvent(actor, null, ip, "NUMBER_FORMAT_CHANGED", "number_sequence", docType, null, null,
            Map.of("docType", docType, "format", parsed.pattern())));
        return info(docType);
    }

    /** What the next number would look like with {@code candidateFormat}, without saving or consuming anything. */
    public String preview(String docType, String candidateFormat) {
        Row row = row(docType);
        return render(row, NumberFormat.parse(candidateFormat, row.reset()));
    }

    private NumberSequenceInfo info(String docType) {
        Row row = row(docType);
        String next;
        try {
            next = render(row, NumberFormat.parse(row.format(), row.reset()));
        } catch (RuntimeException e) {
            next = null; // a stored format that no longer parses is shown without a preview, not hidden
        }
        return new NumberSequenceInfo(docType, row.name(), row.format(), row.reset(), row.lastValue(), next);
    }

    private String render(Row row, NumberFormat format) {
        LocalDate today = today();
        long value = peekValue(row, today);
        int year = row.reset() == ResetRule.YEARLY ? periodStart(row.reset(), today).getYear() : today.getYear();
        return format.render(value, year, format.needsDevice() ? "DEVICE" : null);
    }

    /** The value {@link #next} would issue now. Same rules as {@code ISSUE_SQL}. */
    static long peekValue(Row row, LocalDate today) {
        if (row.reset() == ResetRule.NEVER) {
            return row.lastValue() + 1;
        }
        LocalDate period = periodStart(row.reset(), today);
        return row.lastReset() == null || row.lastReset().isBefore(period) ? 1 : row.lastValue() + 1;
    }

    private static LocalDate periodStart(ResetRule reset, LocalDate today) {
        return reset == ResetRule.YEARLY ? today.withDayOfYear(1) : today;
    }

    private Row row(String docType) {
        return jdbc.query("SELECT name, format, reset, last_value, last_reset FROM core.number_sequence "
            + "WHERE doc_type = ?", rs -> {
                if (!rs.next()) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                }
                java.sql.Date lastReset = rs.getDate("last_reset");
                return new Row(rs.getString("name"), rs.getString("format"), ResetRule.valueOf(rs.getString("reset")),
                    rs.getLong("last_value"), lastReset == null ? null : lastReset.toLocalDate());
            }, docType);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(HOSPITAL_ZONE));
    }

    private record Issued(long value, String format, ResetRule reset, LocalDate lastReset) {
    }

    record Row(String name, String format, ResetRule reset, long lastValue, LocalDate lastReset) {
    }
}
