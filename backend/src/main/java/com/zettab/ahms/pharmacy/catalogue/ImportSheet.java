package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.shared.error.FieldIssue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The header and cell rules every import of this module follows. When {@code unknown} or {@code missing} names a
 * column, nothing in the file may be imported.
 */
record ImportSheet(SpreadsheetReader.Row header, List<SpreadsheetReader.Row> data, Map<String, Integer> columns,
        List<String> unknown, List<String> missing) {

    private static final int MAX_NAMED_COLUMNS = 10;
    private static final int MAX_COLUMN_NAME = 40;
    /** The one column a date belongs in. */
    private static final String DATE_COLUMN = "expiry_date";

    static ImportSheet of(List<SpreadsheetReader.Row> rows, List<String> required, List<String> optional) {
        SpreadsheetReader.Row header = rows.get(0);
        Map<String, Integer> columns = new HashMap<>();
        List<String> unknown = new ArrayList<>();
        for (int c = 0; c < header.cells().size(); c++) {
            String name = header.cell(c).text().strip().toLowerCase(Locale.ROOT);
            boolean known = required.contains(name) || optional.contains(name);
            boolean empty = name.isEmpty() && columnIsEmpty(rows, c);
            // A repeated column is refused too: one of the two would be silently ignored.
            if (!empty && (!known || columns.putIfAbsent(name, c) != null) && unknown.size() < MAX_NAMED_COLUMNS) {
                unknown.add(name.length() > MAX_COLUMN_NAME ? name.substring(0, MAX_COLUMN_NAME) : name);
            }
        }
        List<String> missing = required.stream().filter(n -> !columns.containsKey(n)).toList();
        return new ImportSheet(header, rows.subList(1, rows.size()), columns, unknown, missing);
    }

    boolean readable() {
        return unknown.isEmpty() && missing.isEmpty();
    }

    /**
     * The filled cells of a row by column name. A cell that may not be used is left out and reported.
     *
     * @param textColumns free text, which may not start like a formula
     */
    Map<String, String> values(SpreadsheetReader.Row row, Set<String> textColumns, List<FieldIssue> issues) {
        Map<String, String> values = new HashMap<>();
        columns.forEach((name, column) -> {
            SpreadsheetReader.Cell cell = row.cell(column);
            // Tidied, so that an invisible non-breaking space is neither a value nor part of one.
            String tidy = ItemValidator.tidy(cell.text());
            String text = tidy == null ? "" : tidy;
            // A text starting like a formula could run when the list is later exported to a spreadsheet.
            boolean looksLikeFormula = textColumns.contains(name) && !text.isEmpty()
                && "=+-@".indexOf(text.charAt(0)) >= 0;
            if (cell.formula() || looksLikeFormula) {
                issues.add(FieldIssue.of(field(name), "formulaNotAllowed"));
            } else if (cell.error()) {
                issues.add(FieldIssue.of(field(name), "cellError"));
            } else if (cell.date() && !name.equals(DATE_COLUMN)) {
                // What is shown is not what is stored: "1/2" in a quantity is kept as a day count of some 46,000.
                issues.add(FieldIssue.of(field(name), "dateNotText"));
            } else if (cell.reformatted() && textColumns.contains(name)) {
                issues.add(FieldIssue.of(field(name), "numberNotText"));
            } else if (!text.isEmpty()) {
                values.put(name, text);
            }
        });
        // Nobody sees a hidden or filtered-out row, so nobody means it to be imported.
        if (row.hidden()) {
            issues.add(FieldIssue.of("row", "hiddenRow"));
        }
        // Cells past the last heading would be dropped in silence: an unquoted "1,000" reads as 1.
        if (row.cells().stream().skip(header.cells().size()).anyMatch(c -> !c.text().isBlank() || c.formula())) {
            issues.add(FieldIssue.of("row", "extraCells"));
        }
        return values;
    }

    /** The API field name of a column: {@code name_en} is {@code nameEn}, {@code form} is {@code formCode}. */
    static String field(String column) {
        if (column.equals("form")) {
            return "formCode";
        }
        StringBuilder name = new StringBuilder();
        boolean upper = false;
        for (char c : column.toCharArray()) {
            if (c == '_') {
                upper = true;
            } else {
                name.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return name.toString();
    }

    private static boolean columnIsEmpty(List<SpreadsheetReader.Row> rows, int column) {
        return rows.stream().allMatch(r -> r.cell(column).text().isBlank() && !r.cell(column).formula());
    }
}
