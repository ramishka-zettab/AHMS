package com.zettab.ahms.reports;

import com.zettab.ahms.security.SqlFragment;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * One report. It describes a query and never runs it: {@code ReportRunner} does, inside the scope filter, so a
 * report cannot leave the filter out. Implement it as a bean in the module that owns the tables. The filter cannot
 * see inside a subquery or a total computed by the select, so every report needs its own negative scope test.
 */
public interface ReportDefinition {

    /** Stable id, used in the URL, the file name, the logs and the bundle key {@code report.<code>.title}. */
    String code();

    ReportScope scope();

    /** True for a report of how things stand now: it takes no period, and {@code select} is given today. */
    default boolean snapshot() {
        return false;
    }

    List<ReportColumn> columns();

    /** The rows of the period, with no {@code ORDER BY}; its output must include the scope column. */
    SqlFragment select(ReportPeriod period);

    /** Constant text over the select's output columns. */
    String orderBy();

    /** One row, a value per column in column order. */
    List<Object> row(ResultSet rs, ReportText text) throws SQLException;

    /** Classpath path of the {@code .jrxml} template. */
    String template();
}
