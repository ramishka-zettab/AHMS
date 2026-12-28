package com.zettab.ahms.settings;

import com.zettab.ahms.shared.error.FieldIssue;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The one rule across settings (AHMS-247): the duplicate flag threshold must be a score two patient records can reach,
 * or duplicate detection is silently off. The highest score is the larger name weight (a name is either the same or
 * similar, never both) plus the date of birth, mobile and NIC weights, as {@code DuplicateScorer} adds them.
 */
final class DuplicateThresholdRule {

    /** Every setting the rule reads. A save that changes one has to lock all of them. */
    static final Set<String> KEYS = Set.of(SettingKeys.LIMITS_DUPLICATE_SAME_NAME,
        SettingKeys.LIMITS_DUPLICATE_SIMILAR_NAME, SettingKeys.LIMITS_DUPLICATE_SAME_DOB,
        SettingKeys.LIMITS_DUPLICATE_SAME_PHONE, SettingKeys.LIMITS_DUPLICATE_SAME_NIC,
        SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD);

    private DuplicateThresholdRule() {
    }

    /**
     * @param after   the value of every key in {@link #KEYS} once the save is applied
     * @param changed the keys in {@link #KEYS} whose value the save changes
     * @return nothing when the rule holds; else the threshold if it was changed, or the changed weights
     */
    static List<FieldIssue> check(Map<String, String> after, Set<String> changed) {
        long highest = Math.max(number(after, SettingKeys.LIMITS_DUPLICATE_SAME_NAME),
            number(after, SettingKeys.LIMITS_DUPLICATE_SIMILAR_NAME))
            + number(after, SettingKeys.LIMITS_DUPLICATE_SAME_DOB)
            + number(after, SettingKeys.LIMITS_DUPLICATE_SAME_PHONE)
            + number(after, SettingKeys.LIMITS_DUPLICATE_SAME_NIC);
        if (number(after, SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD) <= highest) {
            return List.of();
        }
        Set<String> named = changed.contains(SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD)
            ? Set.of(SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD) : changed;
        return named.stream().sorted().map(key -> FieldIssue.of(key, "DuplicateThreshold")).toList();
    }

    private static long number(Map<String, String> values, String key) {
        return Long.parseLong(values.get(key));
    }
}
