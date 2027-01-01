package com.zettab.ahms.treatment;

import java.time.LocalDate;

/**
 * A package sold to a patient, and what is left of it.
 *
 * @param charged     false when a non-paying patient was not charged
 * @param cancellable true while no session was used and the days for cancelling are not over
 */
public record EntitlementView(long id, String entitlementNo, String pid, String patientName, String packageNameEn,
        String packageNameSi, String packageNameTa, int sessionsTotal, int sessionsUsed, LocalDate validFrom,
        LocalDate validTo, EntitlementState state, boolean charged, boolean cancellable) {
}
