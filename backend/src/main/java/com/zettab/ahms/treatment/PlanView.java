package com.zettab.ahms.treatment;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * A patient's treatment plan.
 *
 * @param admissionNo null for a plan outside an admission
 * @param versions    newest first; the first one is in force
 * @param comparison  the version in force against its package
 */
public record PlanView(long id, String admissionNo, List<Version> versions, PlanComparison comparison) {

    public record Version(int version, LocalDate startDate, Long entitlementId, Instant createdAt, List<Line> lines) {
    }

    public record Line(long id, long therapyId, String therapyNameEn, String therapyNameSi, String therapyNameTa,
            int fromDay, int toDay, PlanFrequency frequency, LocalTime time) {
    }
}
