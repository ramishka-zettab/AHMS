package com.zettab.ahms.reports;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.SqlFragment;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The only class that runs report SQL. The scope filter is outside the report's own query, so nothing written in that
 * query (an {@code OR}, for example) can widen it.
 */
@Component
class ReportRunner {

    private final JdbcTemplate jdbc;

    ReportRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<List<Object>> rows(ReportDefinition report, AhmsPrincipal principal, ReportPeriod period, ReportText text,
            int limit, long offset) {
        List<Object> params = new ArrayList<>();
        String scoped = scoped(report, principal, period, params);
        params.add(limit);
        params.add(offset);
        return jdbc.query("SELECT *" + scoped + " ORDER BY " + report.orderBy() + " LIMIT ? OFFSET ?",
            (rs, n) -> report.row(rs, text), params.toArray());
    }

    long count(ReportDefinition report, AhmsPrincipal principal, ReportPeriod period) {
        List<Object> params = new ArrayList<>();
        String scoped = scoped(report, principal, period, params);
        return jdbc.queryForObject("SELECT count(*)" + scoped, Long.class, params.toArray());
    }

    private static String scoped(ReportDefinition report, AhmsPrincipal principal, ReportPeriod period,
            List<Object> params) {
        SqlFragment select = report.select(period);
        SqlFragment scope = report.scope().filter(principal);
        params.addAll(select.params());
        params.addAll(scope.params());
        return " FROM (" + select.sql() + ") report WHERE " + scope.sql();
    }
}
