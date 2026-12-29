package com.zettab.ahms.audit;

import com.zettab.ahms.shared.csv.CsvWriter;
import java.io.IOException;
import java.io.Writer;

/** Writes audit rows as CSV (RFC 4180) and guards against spreadsheet formula injection. */
final class AuditCsv {

    private static final String HEADER =
        "id,at,user_id,device_id,ip_address,action,entity,entity_id,before_hash,after_hash,details";
    private static final String LINE_END = "\r\n";
    private static final char SEPARATOR = ',';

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

    /** One cell, by the rules of {@link CsvWriter}. */
    static String cell(String value) {
        return CsvWriter.cell(value);
    }
}
