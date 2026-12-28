package com.zettab.ahms.settings;

import com.zettab.ahms.shared.error.FieldIssue;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The one rule across settings (AHMS-247): the duplicate flag threshold must be a score two patient records can reach,
 * or duplicate detection is silently off. The highest score is the larger name weight (a name is either the same or
 * similar, never both) plus the date of birth, mobile and NIC weights, as {@code DuplicateScorer} adds them. With a
 * name edit limit of 0 only equal names match, so the similar-name weight cannot be scored.
 */
final class DuplicateThresholdRule {

    /** Every setting the rule reads. A save that changes one has to lock all of them. */
    static final Set<String> KEYS = Set.of(SettingKeys.LIMITS_DUPLICATE_SAME_NAME,
        SettingKeys.LIMITS_DUPLICATE_SIMILAR_NAME, SettingKeys.LIMITS_DUPLICATE_SAME_DOB,
        SettingKeys.LIMITS_DUPLICATE_SAME_PHONE, SettingKeys.LIMITS_DUPLICATE_SAME_NIC,
        SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD, SettingKeys.LIMITS_DUPLICATE_NAME_MAX_EDITS);

    private DuplicateThresholdRule() {
    }

    /**
     * @param after   the value of every key in {@link #KEYS} once the save is applied
     * @param changed the keys in {@link #KEYS} whose value the save changes
     * @return nothing when the rule holds; else the threshold if it was changed, or the other changed keys
     */
    static List<FieldIssue> check(Map<String, String> after, Set<String> changed) {
        boolean similarCounts = number(after, SettingKeys.LIMITS_DUPLICATE_NAME_MAX_EDITS) > 0;
        long highest = Math.max(number(after, SettingKeys.LIMITS_DUPLICATE_SAME_NAME),
            similarCounts ? number(after, SettingKeys.LIMITS_DUPLICATE_SIMILAR_NAME) : 0)
            + number(after, SettingKeys.LIMITS_DUPLICATE_SAME_DOB)
            + number(after, SettingKeys.LIMITS_DUPLICATE_SAME_PHONE)
            + number(after, SettingKeys.LIMITS_DUPLICATE_SAME_NIC);
        if (number(after, SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD) <= highest) {
            return List.of();
        }
        return causes(changed, similarCounts).stream().sorted().map(key -> FieldIssue.of(key, "DuplicateThreshold")).toList();
    }

    /** The changed keys to mark. An edit limit above 0 takes no points away, so it is marked only if alone. */
    private static Set<String> causes(Set<String> changed, boolean similarCounts) {
        if (changed.contains(SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD)) {
            return Set.of(SettingKeys.LIMITS_DUPLICATE_FLAG_THRESHOLD);
        }
        Set<String> causes = new HashSet<>(changed);
        if (similarCounts) {
            causes.remove(SettingKeys.LIMITS_DUPLICATE_NAME_MAX_EDITS);
        }
        return causes.isEmpty() ? changed : causes;
    }

    private static long number(Map<String, String> values, String key) {
        return Long.parseLong(values.get(key));
    }
}
