package com.zettab.ahms.audit;

import java.time.LocalDate;

/**
 * One export or print. Codes and counts only, no personal data: rows can never be changed or removed.
 *
 * @param auditEventId the audit row written for the same action
 * @param documentCode what was produced, e.g. a report code
 * @param output       {@code PDF}, {@code CSV} or {@code PRINT}
 * @param language     {@code en}, {@code si} or {@code ta}
 * @param from         first day covered, or null
 * @param to           last day covered, or null
 * @param rowCount     rows in the document, or null
 */
public record PrintLogEntry(long auditEventId, String userId, String documentCode, String output, String language,
        LocalDate from, LocalDate to, Integer rowCount) {
}
