package com.zettab.ahms.treatment;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Planned therapy days against the package. One package session is one therapy day, however many therapies it has. This
 * is a forecast: a charge is sent when a session is completed (AHMS-69).
 *
 * @param plannedDays  the therapy days of the plan
 * @param separateDays how many of them are charged separately
 * @param days         each therapy day, in order
 */
public record PlanComparison(int plannedDays, int separateDays, List<Day> days) {

    public record Day(LocalDate date, DayState state) {
    }

    public enum DayState {
        /** Used a session of the package. */
        USED,
        /** A session of the package is left for it. */
        IN_PACKAGE,
        /** Outside the days of the package, or no session is left: charged separately. */
        SEPARATE,
        /** Over without using a session, for example because the therapy was skipped. */
        NOT_USED
    }

    /**
     * What a plan can take from its package.
     *
     * @param usedDays  the days that already used a session, planned or not
     * @param otherDays the therapy days of the patient's other plans on the same package, which take its sessions too
     */
    record Cover(LocalDate validFrom, LocalDate validTo, int sessionsTotal, Set<LocalDate> usedDays,
            Set<LocalDate> otherDays) {

        private static final Cover NONE = new Cover(LocalDate.MAX, LocalDate.MIN, 0, Set.of(), Set.of());
    }

    /** @param cover null for a plan without a package, or whose package was cancelled */
    static PlanComparison of(PlanDetails plan, Cover cover, LocalDate today) {
        Cover from = cover == null ? Cover.NONE : cover;
        int left = from.sessionsTotal() - from.usedDays().size();
        int separate = 0;
        List<Day> days = new ArrayList<>();
        SortedSet<LocalDate> own = therapyDays(plan);
        SortedSet<LocalDate> all = new TreeSet<>(own);
        all.addAll(from.otherDays());
        // The sessions go to the earliest days, whichever plan they are in.
        for (LocalDate date : all) {
            DayState state;
            if (from.usedDays().contains(date)) {
                state = DayState.USED;
            } else if (date.isBefore(from.validFrom()) || date.isAfter(from.validTo())) {
                state = DayState.SEPARATE;
            } else if (date.isBefore(today)) {
                state = DayState.NOT_USED;
            } else if (left > 0) {
                state = DayState.IN_PACKAGE;
                left--;
            } else {
                state = DayState.SEPARATE;
            }
            if (!own.contains(date)) {
                continue;
            }
            if (state == DayState.SEPARATE) {
                separate++;
            }
            days.add(new Day(date, state));
        }
        return new PlanComparison(days.size(), separate, days);
    }

    static SortedSet<LocalDate> therapyDays(PlanDetails plan) {
        SortedSet<LocalDate> days = new TreeSet<>();
        for (PlanDetails.Line line : plan.lines()) {
            for (int day = line.fromDay(); day <= line.toDay(); day++) {
                if (line.frequency().isOn(day - line.fromDay())) {
                    days.add(plan.startDate().plusDays(day - 1L));
                }
            }
        }
        return days;
    }
}
