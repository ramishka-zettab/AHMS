package com.zettab.ahms.identity;

import com.zettab.ahms.security.ScopeLevel;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The stores access is set for, until stock locations arrive with the stock engine. */
final class Stores {

    static final List<String> CODES = List.of("S1", "S2");

    private Stores() {
    }

    static void requireKnown(Map<String, ScopeLevel> levels) {
        if (!CODES.containsAll(levels.keySet())) {
            throw new InvalidInputException(List.of(FieldIssue.of("stores", "UnknownStore")));
        }
    }

    /** Every store with its level, NONE where nothing is set. */
    static Map<String, ScopeLevel> complete(Map<String, ScopeLevel> levels) {
        Map<String, ScopeLevel> all = new LinkedHashMap<>();
        CODES.forEach(code -> all.put(code, levels.getOrDefault(code, ScopeLevel.NONE)));
        return all;
    }

    /** For the audit log: codes only, in a fixed order. */
    static String describe(Map<String, ScopeLevel> levels) {
        return complete(levels).entrySet().stream()
            .map(e -> e.getKey() + ":" + e.getValue())
            .collect(Collectors.joining(","));
    }
}
