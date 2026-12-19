package com.zettab.ahms.audit;

import java.io.IOException;
import java.io.Writer;

/** Writes audit rows as CSV (RFC 4180) and guards against spreadsheet formula injection. */
final class AuditCsv {

    private static final String HEADER =
        "id,at,user_id,device_id,ip_address,action,entity,entity_id,before_hash,after_hash,details";
    private static final String LINE_END = "\r\n";
    private static final char SEPARATOR = ',';
    private static final char QUOTE = '"';
    private static final char FORMULA_GUARD = '\'';
    private static final String FORMULA_STARTS = "=+-@\t\r";
    private static final String QUOTE_TRIGGERS = ",\"\r\n";

    private AuditCsv() {
    }

    static void writeHeader(Writer out) throws IOException {
        out.write(HEADER);
        out.write(LINE_END);
    }

    static void writeRow(Writer out, AuditLogEntry e) throws IOException {
        String[] cells = {
            Long.toString(e.id()), e.at().toString(), e.userId(), e.deviceId(), e.ipAddress(), e.action(),
            e.entity(), e.entityId(), e.beforeHash(), e.afterHash(), e.details()};
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                out.write(SEPARATOR);
            }
            out.write(cell(cells[i]));
        }
        out.write(LINE_END);
    }

    /** One cell: null is empty, formula-like starts get a {@code '} prefix, special characters force quoting. */
    static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String text = FORMULA_STARTS.indexOf(value.charAt(0)) >= 0 ? FORMULA_GUARD + value : value;
        boolean quote = false;
        for (int i = 0; i < text.length() && !quote; i++) {
            quote = QUOTE_TRIGGERS.indexOf(text.charAt(i)) >= 0;
        }
        if (!quote) {
            return text;
        }
        return QUOTE + text.replace("\"", "\"\"") + QUOTE;
    }
}
