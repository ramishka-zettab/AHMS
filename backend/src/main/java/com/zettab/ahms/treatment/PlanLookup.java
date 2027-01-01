package com.zettab.ahms.treatment;

import java.time.LocalDate;
import java.util.List;

/**
 * One patient's plans, and what a new or changed plan can use.
 *
 * @param admissionNo the open admission, which a new plan belongs to; null when the patient is not admitted
 * @param packages    the patient's packages that were not cancelled, newest first
 * @param therapies   the therapies in use
 */
public record PlanLookup(String pid, String patientName, String sexCode, String admissionNo, List<Package> packages,
        List<Therapy> therapies, List<PlanView> plans) {

    public record Package(long id, String entitlementNo, String nameEn, String nameSi, String nameTa,
            int sessionsTotal, int sessionsUsed, LocalDate validFrom, LocalDate validTo) {
    }

    public record Therapy(long id, String nameEn, String nameSi, String nameTa, int durationMinutes, String roomType,
            int staffCount) {
    }
}
