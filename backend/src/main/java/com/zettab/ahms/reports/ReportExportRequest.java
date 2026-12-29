package com.zettab.ahms.reports;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

/** What to export. {@code PRINT} is the PDF, logged as a print. */
public record ReportExportRequest(@NotNull Output output, String lang, String range, LocalDate from, LocalDate to) {

    public enum Output { PDF, CSV, PRINT }
}
