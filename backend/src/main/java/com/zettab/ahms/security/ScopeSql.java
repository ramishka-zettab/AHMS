package com.zettab.ahms.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
        return in(column, new ArrayList<>(scope.storeLocations(access, actionKey)));
    }

    /**
     * For reads that need the view key of each store as well as the store level (AHMS-146). A location counts only
     * when the user may read it and holds its key; a limited grant is enough to read.
     *
     * @param viewKeys location code to the permission key that shows it
     */
    public static SqlFragment storeReadIn(String column, DataScope scope, Map<String, String> viewKeys) {
        checkColumn(column);
        List<Object> locations = new ArrayList<>();
        new TreeMap<>(viewKeys).forEach((location, key) -> {
            if (scope.holds(key) && scope.storeLocations(StoreAccess.READ, key).contains(location)) {
                locations.add(location);
            }
        });
        return in(column, locations);
    }

    private static SqlFragment in(String column, List<Object> values) {
        if (values.isEmpty()) {
            return new SqlFragment(NO_ROWS, List.of());
        }
        String marks = String.join(", ", values.stream().map(v -> "?").toList());
        return new SqlFragment(column + " IN (" + marks + ")", values);
    }

    /** {@code column = ?} for a limited grant, {@code 1 = 1} for a full grant, {@code 1 = 0} when not held. */
    public static SqlFragment ownedBy(String column, DataScope scope, String key, long userId) {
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
