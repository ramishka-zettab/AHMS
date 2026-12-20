package com.zettab.ahms.patient.duplicate;

import java.time.Instant;
import java.util.List;

/**
 * A flag with both patients, for the review queue and the side-by-side compare.
 *
 * @param status          OPEN, NOT_DUPLICATE or CONFIRMED
 * @param reasons         the rule keys that matched, e.g. SAME_NAME
 * @param primaryPatientId the patient to keep as primary when CONFIRMED, else null
 */
public record DuplicateFlagView(long id, String status, int score, List<String> reasons, Instant createdAt,
        String decisionReason, Long primaryPatientId, String decidedBy, Instant decidedAt, DuplicatePatient patient,
        DuplicatePatient candidate) {
}
