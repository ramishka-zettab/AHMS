package com.zettab.ahms.patient.duplicate;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Scores how likely two patient records are the same person. Pure: all weights come from the rules passed in. */
final class DuplicateScorer {

    private DuplicateScorer() {
    }

    static DuplicateScore score(PatientProfile a, PatientProfile b, DuplicateRules rules) {
        int total = 0;
        List<String> reasons = new ArrayList<>();

        String nameA = fullName(a);
        String nameB = fullName(b);
        if (!nameA.isEmpty() && !nameB.isEmpty()) {
            if (nameA.equals(nameB)) {
                total += rules.sameName();
                reasons.add(DuplicateRules.SAME_NAME);
            } else if (NameNormaliser.distance(nameA, nameB) <= rules.similarNameMaxEdits()) {
                total += rules.similarName();
                reasons.add(DuplicateRules.SIMILAR_NAME);
            }
        }
        if (a.dateOfBirth() != null && Objects.equals(a.dateOfBirth(), b.dateOfBirth())) {
            total += rules.sameDob();
            reasons.add(DuplicateRules.SAME_DOB);
        }
        String phoneA = clean(a.mobile());
        if (!phoneA.isEmpty() && phoneA.equals(clean(b.mobile()))) {
            total += rules.samePhone();
            reasons.add(DuplicateRules.SAME_PHONE);
        }
        String nicA = clean(a.nic()).toUpperCase(java.util.Locale.ROOT);
        if (!nicA.isEmpty() && nicA.equals(clean(b.nic()).toUpperCase(java.util.Locale.ROOT))) {
            total += rules.sameNic();
            reasons.add(DuplicateRules.SAME_NIC);
        }
        return new DuplicateScore(total, List.copyOf(reasons), total >= rules.flagThreshold());
    }

    private static String fullName(PatientProfile p) {
        return NameNormaliser.normalise(clean(p.firstName()) + " " + clean(p.lastName()));
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
