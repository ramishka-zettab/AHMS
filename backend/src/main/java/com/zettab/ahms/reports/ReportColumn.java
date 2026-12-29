package com.zettab.ahms.reports;

/** A column: its bundle key is {@code column.<key>} and its template field is {@code <key>}. */
public record ReportColumn(String key, Type type) {

    /** A {@code NUMBER} cell is a {@code BigDecimal}, a {@code DATE_TIME} cell an {@code Instant}. */
    public enum Type { TEXT, NUMBER, DATE_TIME }

    public static ReportColumn text(String key) {
        return new ReportColumn(key, Type.TEXT);
    }

    public static ReportColumn number(String key) {
        return new ReportColumn(key, Type.NUMBER);
    }

    public static ReportColumn dateTime(String key) {
        return new ReportColumn(key, Type.DATE_TIME);
    }
}
