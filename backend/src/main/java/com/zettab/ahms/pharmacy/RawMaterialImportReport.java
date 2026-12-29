package com.zettab.ahms.pharmacy;

import com.zettab.ahms.shared.error.FieldIssue;
import java.util.List;

/**
 * What an import found. Nothing is written by a dry run or when any row is rejected.
 *
 * @param rows one per data row; {@code line} counts the header as line 1
 */
public record RawMaterialImportReport(boolean dryRun, int accepted, int rejected, int imported, List<Row> rows) {

    /** A row with no errors was accepted. The rejected values are never repeated back, only the code. */
    public record Row(int line, String code, List<FieldIssue> errors) {
    }
}
