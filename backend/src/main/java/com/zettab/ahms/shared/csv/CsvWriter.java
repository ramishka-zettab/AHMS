package com.zettab.ahms.shared.csv;

import java.math.BigDecimal;
import java.util.List;

/**
 * Writes comma-separated text (RFC 4180). Text that a spreadsheet would run as a formula gets a {@code '} prefix.
 * A {@link BigDecimal} is a number, so it is written plain: a negative one must not become text.
 */
public final class CsvWriter {

    private static final String LINE_END = "\r\n";
    private static final char SEPARATOR = ',';
    private static final char QUOTE = '"';
    private static final char FORMULA_GUARD = '\'';
    private static final String FORMULA_STARTS = "=+-@\t\r";
    private static final String QUOTE_TRIGGERS = ",\"\r\n";

    private CsvWriter() {
    }

    public static void line(StringBuilder out, List<?> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                out.append(SEPARATOR);
            }
            out.append(cell(values.get(i)));
        }
        out.append(LINE_END);
    }

    /** One cell: null is empty, formula-like text is guarded, special characters force quoting. */
    public static String cell(Object value) {
        if (value instanceof BigDecimal number) {
            return number.stripTrailingZeros().toPlainString();
        }
        String text = value == null ? "" : value.toString();
        if (text.isEmpty()) {
            return "";
        }
        if (FORMULA_STARTS.indexOf(text.charAt(0)) >= 0) {
            text = FORMULA_GUARD + text;
        }
        if (text.chars().noneMatch(c -> QUOTE_TRIGGERS.indexOf(c) >= 0)) {
            return text;
        }
        return QUOTE + text.replace("\"", "\"\"") + QUOTE;
    }
}
