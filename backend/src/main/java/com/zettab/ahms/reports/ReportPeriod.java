package com.zettab.ahms.reports;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Whole days in the hospital's calendar, both ends included. */
public record ReportPeriod(LocalDate from, LocalDate to) {

    static final ZoneId ZONE = ZoneId.of("Asia/Colombo");
    private static final String CUSTOM = "CUSTOM";
    private static final Map<String, Integer> DAYS = Map.of("LAST_7_DAYS", 7, "LAST_30_DAYS", 30, "LAST_90_DAYS", 90);
    /** A typing mistake, not a real date; it also keeps dates inside what PostgreSQL stores. */
    private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);
    private static final LocalDate LATEST = LocalDate.of(9999, 1, 1);

    /** A fixed range ends today and counts today; {@code CUSTOM} takes both dates. */
    static ReportPeriod of(String range, LocalDate from, LocalDate to, Clock clock) {
        List<FieldIssue> issues = new ArrayList<>();
        Integer days = range == null ? null : DAYS.get(range);
        if (CUSTOM.equals(range)) {
            checkDate(issues, "from", from);
            checkDate(issues, "to", to);
            if (issues.isEmpty() && to.isBefore(from)) {
                issues.add(FieldIssue.of("to", "DateOrder"));
            }
        } else if (days == null) {
            issues.add(FieldIssue.of("range", range == null ? "NotNull" : "Unknown"));
        } else {
            if (from != null) {
                issues.add(FieldIssue.of("from", "Null"));
            }
            if (to != null) {
                issues.add(FieldIssue.of("to", "Null"));
            }
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        if (days == null) {
            return new ReportPeriod(from, to);
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZONE);
        return new ReportPeriod(today.minusDays(days - 1L), today);
    }

    private static void checkDate(List<FieldIssue> issues, String field, LocalDate date) {
        if (date == null) {
            issues.add(FieldIssue.of(field, "NotNull"));
        } else if (date.isBefore(EARLIEST) || date.isAfter(LATEST)) {
            issues.add(FieldIssue.of(field, "Size"));
        }
    }

    /** The first instant of the period. */
    public Instant start() {
        return from.atStartOfDay(ZONE).toInstant();
    }

    /** The first instant after the period. */
    public Instant endExclusive() {
        return to.plusDays(1).atStartOfDay(ZONE).toInstant();
    }
}
