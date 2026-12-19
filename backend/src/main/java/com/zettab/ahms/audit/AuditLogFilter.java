package com.zettab.ahms.audit;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * What to look for in the audit log. Every part is optional; a blank text is treated as absent.
 *
 * @param userId exact user id
 * @param from   rows at or after this instant
 * @param to     rows before this instant
 * @param q      case-insensitive "contains" match on action, entity, entity id and user id
 */
public record AuditLogFilter(String userId, Instant from, Instant to, String q) {

    /** Size of the audit columns {@code user_id} and the longest text a search may use. */
    public static final int MAX_TEXT_LENGTH = 100;

    private static final char ESCAPE = '\\';

    public AuditLogFilter {
        userId = blankToNull(userId);
        q = blankToNull(q);
        List<FieldIssue> issues = new ArrayList<>();
        if (userId != null && userId.length() > MAX_TEXT_LENGTH) {
            issues.add(FieldIssue.of("userId", "Size"));
        }
        if (q != null && q.length() > MAX_TEXT_LENGTH) {
            issues.add(FieldIssue.of("q", "Size"));
        }
        if (from != null && to != null && from.isAfter(to)) {
            issues.add(FieldIssue.of("to", "Range"));
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
    }

    /** The {@code ILIKE ... ESCAPE '\'} pattern for {@link #q()}, with {@code % _ \} matching literally; null when absent. */
    public String qPattern() {
        if (q == null) {
            return null;
        }
        StringBuilder pattern = new StringBuilder("%");
        for (char c : q.toCharArray()) {
            if (c == '%' || c == '_' || c == ESCAPE) {
                pattern.append(ESCAPE);
            }
            pattern.append(c);
        }
        return pattern.append('%').toString();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
