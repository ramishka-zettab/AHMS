package com.zettab.ahms.patient.duplicate;

import java.util.Map;

/**
 * The weights, the flag threshold and the name closeness, as held in the {@code limits.duplicate_*}
 * settings. Nothing here has a default: a missing value is a configuration error, not a reason to guess.
 */
public record DuplicateRules(int sameName, int similarName, int sameDob, int samePhone, int sameNic,
        int flagThreshold, int similarNameMaxEdits) {

    static final String SAME_NAME = "SAME_NAME";
    static final String SIMILAR_NAME = "SIMILAR_NAME";
    static final String SAME_DOB = "SAME_DOB";
    static final String SAME_PHONE = "SAME_PHONE";
    static final String SAME_NIC = "SAME_NIC";
    static final String FLAG_THRESHOLD = "FLAG_THRESHOLD";
    static final String SIMILAR_NAME_MAX_EDITS = "SIMILAR_NAME_MAX_EDITS";

    public static DuplicateRules from(Map<String, Integer> values) {
        return new DuplicateRules(get(values, SAME_NAME), get(values, SIMILAR_NAME), get(values, SAME_DOB),
            get(values, SAME_PHONE), get(values, SAME_NIC), get(values, FLAG_THRESHOLD),
            get(values, SIMILAR_NAME_MAX_EDITS));
    }

    private static int get(Map<String, Integer> values, String key) {
        Integer value = values.get(key);
        if (value == null) {
            throw new IllegalStateException("No duplicate check setting for " + key);
        }
        return value;
    }
}
