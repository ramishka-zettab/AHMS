package com.zettab.ahms.reports;

/** @param snapshot the report is of today and takes no period */
public record ReportSummaryView(String code, String title, boolean snapshot) {
}
