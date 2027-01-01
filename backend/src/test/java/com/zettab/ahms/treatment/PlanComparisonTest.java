package com.zettab.ahms.treatment;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.treatment.PlanComparison.Cover;
import com.zettab.ahms.treatment.PlanComparison.Day;
import com.zettab.ahms.treatment.PlanComparison.DayState;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** AHMS-61: planned therapy days against the package. Day 1 is 1 March 2027, which is also "today" unless said. */
class PlanComparisonTest {

    private static final LocalDate DAY_1 = LocalDate.of(2027, 3, 1);

    private static PlanDetails.Line line(int from, int to, PlanFrequency frequency) {
        return new PlanDetails.Line(1L, from, to, frequency, LocalTime.of(9, 0));
    }

    private static PlanDetails plan(PlanDetails.Line... lines) {
        return new PlanDetails(DAY_1, null, List.of(lines));
    }

    private static Cover cover(int sessions, int validDays, LocalDate... used) {
        return new Cover(DAY_1, DAY_1.plusDays(validDays - 1L), sessions, Set.of(used), Set.of());
    }

    private static List<DayState> states(PlanComparison comparison) {
        return comparison.days().stream().map(Day::state).toList();
    }

    @ParameterizedTest
    @CsvSource({"DAILY,1,4,1 2 3 4", "ALTERNATE_DAYS,2,7,2 4 6", "TWICE_A_WEEK,1,15,1 4 8 11 15",
        "TWICE_A_WEEK,3,6,3 6", "DAILY,5,5,5"})
    void aLineIsGivenOnItsDays(PlanFrequency frequency, int from, int to, String days) {
        assertThat(PlanComparison.of(plan(line(from, to, frequency)), null, DAY_1).days().stream()
            .map(day -> String.valueOf(DAY_1.until(day.date()).getDays() + 1))).containsExactly(days.split(" "));
    }

    /** One package session = one therapy day. */
    @Test
    void twoTherapiesOnOneDayAreOneTherapyDay() {
        PlanComparison comparison = PlanComparison.of(plan(line(1, 3, PlanFrequency.DAILY),
            line(1, 3, PlanFrequency.ALTERNATE_DAYS)), cover(3, 30), DAY_1);
        assertThat(comparison.plannedDays()).isEqualTo(3);
        assertThat(comparison.separateDays()).isZero();
        assertThat(states(comparison)).containsOnly(DayState.IN_PACKAGE);
    }

    @Test
    void daysAfterTheLastSessionOrTheLastValidDayAreChargedSeparately() {
        PlanDetails plan = plan(line(1, 4, PlanFrequency.DAILY));
        List<DayState> twoIn = List.of(DayState.IN_PACKAGE, DayState.IN_PACKAGE, DayState.SEPARATE,
            DayState.SEPARATE);
        assertThat(states(PlanComparison.of(plan, cover(2, 30), DAY_1))).isEqualTo(twoIn);
        assertThat(states(PlanComparison.of(plan, cover(9, 2), DAY_1))).isEqualTo(twoIn);
        assertThat(PlanComparison.of(plan, cover(2, 30), DAY_1).separateDays()).isEqualTo(2);
    }

    @Test
    void withoutAPackageEveryDayIsChargedSeparately() {
        assertThat(states(PlanComparison.of(plan(line(1, 2, PlanFrequency.DAILY)), null, DAY_1.plusDays(1))))
            .containsOnly(DayState.SEPARATE);
    }

    /** Day 2 was skipped: its session is still there for a later day. Day 9 was used outside the plan. */
    @Test
    void usedDaysCountAndASkippedDayTakesNothing() {
        PlanComparison comparison = PlanComparison.of(plan(line(1, 5, PlanFrequency.DAILY)),
            cover(4, 30, DAY_1, DAY_1.plusDays(8)), DAY_1.plusDays(2));
        assertThat(states(comparison)).containsExactly(DayState.USED, DayState.NOT_USED, DayState.IN_PACKAGE,
            DayState.IN_PACKAGE, DayState.SEPARATE);
    }

    /** Another plan on the same package has days 1, 3 and 4: three sessions go to days 1, 2 and 3. */
    @Test
    void thePatientsOtherPlanTakesSessionsOfTheSamePackageToo() {
        Cover shared = new Cover(DAY_1, DAY_1.plusDays(29), 3, Set.of(),
            Set.of(DAY_1, DAY_1.plusDays(2), DAY_1.plusDays(3)));
        PlanComparison comparison = PlanComparison.of(plan(line(2, 4, PlanFrequency.DAILY)), shared, DAY_1);
        assertThat(states(comparison)).containsExactly(DayState.IN_PACKAGE, DayState.IN_PACKAGE, DayState.SEPARATE);
        assertThat(comparison.plannedDays()).isEqualTo(3);
        assertThat(comparison.separateDays()).isEqualTo(1);
    }
}
