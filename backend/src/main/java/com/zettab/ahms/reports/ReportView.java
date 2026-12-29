package com.zettab.ahms.reports;

import com.zettab.ahms.shared.paging.PageResult;
import java.time.LocalDate;
import java.util.List;

/** One page of a report as text in the asked language. */
public record ReportView(String code, String title, LocalDate from, LocalDate to, List<Column> columns,
        PageResult<List<String>> rows) {

    public record Column(String key, String label, boolean numeric) {
    }
}
