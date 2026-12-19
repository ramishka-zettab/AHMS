package com.zettab.ahms.patient.duplicate;

import java.util.List;

/** The result of comparing two patients: the total, the rule keys that matched, and whether it reaches the threshold. */
public record DuplicateScore(int score, List<String> reasons, boolean flagged) {
}
