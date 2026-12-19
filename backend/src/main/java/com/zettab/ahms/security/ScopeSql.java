package com.zettab.ahms.security;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Turns {@link DataScope} answers into WHERE fragments with bound parameters. Every list, report, export and print
 * that reads scoped data must add one of these. Only the column name is put into the text, and it is checked.
 */
public final class ScopeSql {

    private static final Pattern COLUMN = Pattern.compile("[a-z_][a-z0-9_.]*");
    static final String NO_ROWS = "1 = 0";
    static final String ALL_ROWS = "1 = 1";

    private ScopeSql() {
    }

    /** {@code column IN (?, ?)} for the allowed locations, or {@code 1 = 0} when there are none. */
    public static SqlFragment storeIn(String column, DataScope scope, StoreAccess access, String actionKey) {
        checkColumn(column);
        List<Object> locations = new ArrayList<>(scope.storeLocations(access, actionKey));
        if (locations.isEmpty()) {
            return new SqlFragment(NO_ROWS, List.of());
        }
        String marks = String.join(", ", locations.stream().map(l -> "?").toList());
        return new SqlFragment(column + " IN (" + marks + ")", locations);
    }

    /** {@code column = ?} for a limited grant, {@code 1 = 1} for a full grant, {@code 1 = 0} when not held. */
    public static SqlFragment ownedBy(String column, DataScope scope, String key, String userId) {
        checkColumn(column);
        if (scope.ownRecordsOnly(key)) {
            return new SqlFragment(column + " = ?", List.of(userId));
        }
        return new SqlFragment(scope.holds(key) ? ALL_ROWS : NO_ROWS, List.of());
    }

    private static void checkColumn(String column) {
        if (column == null || !COLUMN.matcher(column).matches()) {
            throw new IllegalArgumentException("not a plain column name: " + column);
        }
    }
}
