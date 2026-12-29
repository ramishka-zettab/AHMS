package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.shared.error.FieldIssue;
import java.util.List;

/**
 * What a file would do, or did. A file with unknown or missing columns imports nothing. Rejected rows are named by
 * their spreadsheet row number and message keys, never by their values.
 */
public record ImportReport(int rowsRead, int rowsOk, int imported, List<String> unknownColumns,
    List<String> missingColumns, List<RejectedRow> rejected) {

    public record RejectedRow(int row, List<FieldIssue> issues) {
    }
}
