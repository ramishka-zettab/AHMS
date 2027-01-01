package com.zettab.ahms.treatment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.hibernate.validator.constraints.Range;

/**
 * What a version of a plan says, as typed from the doctor's paper.
 *
 * @param startDate     day 1 of the lines
 * @param entitlementId the patient's package the plan uses, or null when every day is charged separately
 */
public record PlanDetails(@NotNull LocalDate startDate, Long entitlementId,
        @NotEmpty @Size(max = 50) List<@NotNull @Valid Line> lines) {

    /** A plan covers a year at most, so one that starts further away than that is a typing mistake. */
    static final int MAX_DAYS = 365;

    public record Line(@NotNull Long therapyId, @NotNull @Range(min = 1, max = MAX_DAYS) Integer fromDay,
            @NotNull @Range(min = 1, max = MAX_DAYS) Integer toDay, @NotNull PlanFrequency frequency,
            @NotNull LocalTime time) {
    }
}
