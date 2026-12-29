package com.zettab.ahms.reports;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.ScopeSql;
import com.zettab.ahms.security.SqlFragment;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Which rows of a report a user may see, and which permission keys open the report. Every report has one; the runner
 * applies it. A new kind of scope (ward, own records, hospital wide) is a new factory here, where review sees it.
 */
public final class ReportScope {

    private final String column;
    private final Map<String, String> viewKeys;

    private ReportScope(String column, Map<String, String> viewKeys) {
        this.column = column;
        this.viewKeys = new TreeMap<>(viewKeys);
    }

    /**
     * Rows belong to a store location.
     *
     * @param column   the column of the report's select that holds the location code
     * @param viewKeys location code to the permission key that shows that store
     */
    public static ReportScope stores(String column, Map<String, String> viewKeys) {
        return new ReportScope(column, viewKeys);
    }

    boolean opens(AhmsPrincipal principal) {
        return viewKeys.values().stream().anyMatch(principal::holds);
    }

    /** Named in the refusal when the user holds none of the keys. */
    String firstKey() {
        return viewKeys.values().iterator().next();
    }

    SqlFragment filter(AhmsPrincipal principal) {
        return ScopeSql.storeReadIn(column, DataScope.of(principal), viewKeys);
    }

    /** The store codes the filter allows, for the audit row. */
    List<Object> locations(AhmsPrincipal principal) {
        return filter(principal).params();
    }
}
