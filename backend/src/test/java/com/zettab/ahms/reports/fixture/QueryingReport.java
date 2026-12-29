package com.zettab.ahms.reports.fixture;

import com.zettab.ahms.reports.ReportColumn;
import com.zettab.ahms.reports.ReportDefinition;
import com.zettab.ahms.reports.ReportPeriod;
import com.zettab.ahms.reports.ReportScope;
import com.zettab.ahms.reports.ReportText;
import com.zettab.ahms.security.SqlFragment;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

/** Deliberately wrong: queries by itself. Not a Spring bean. Used to prove the architecture rule fails on it. */
public class QueryingReport implements ReportDefinition {

    private JdbcTemplate jdbc;

    @Override
    public String code() {
        jdbc.execute("SELECT 1");
        return "querying";
    }

    @Override
    public ReportScope scope() {
        return ReportScope.stores("location_code", Map.of("S1", "store1.view"));
    }

    @Override
    public List<ReportColumn> columns() {
        return List.of();
    }

    @Override
    public SqlFragment select(ReportPeriod period) {
        return new SqlFragment("SELECT 1", List.of());
    }

    @Override
    public String orderBy() {
        return "1";
    }

    @Override
    public List<Object> row(ResultSet rs, ReportText text) {
        return List.of();
    }

    @Override
    public String template() {
        return "none";
    }
}
