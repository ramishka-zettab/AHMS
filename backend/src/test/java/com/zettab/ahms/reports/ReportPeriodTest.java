package com.zettab.ahms.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.shared.error.InvalidInputException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ReportPeriodTest {

    /** 00:30 on 11 March 2030 in Colombo, still 10 March in UTC. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2030-03-10T19:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2030, 3, 11);

    private static ReportPeriod of(String range, LocalDate from, LocalDate to) {
        return ReportPeriod.of(range, from, to, CLOCK);
    }

    private static void refused(String field, String key, String range, LocalDate from, LocalDate to) {
        assertThatThrownBy(() -> of(range, from, to)).isInstanceOfSatisfying(InvalidInputException.class,
            e -> assertThat(e.issues()).anySatisfy(i -> {
                assertThat(i.field()).isEqualTo(field);
                assertThat(i.messageKey()).isEqualTo("validation." + key);
            }));
    }

    @Test
    void aFixedRangeEndsTodayInColomboAndCountsToday() {
        assertThat(of("LAST_7_DAYS", null, null)).isEqualTo(new ReportPeriod(TODAY.minusDays(6), TODAY));
        assertThat(of("LAST_30_DAYS", null, null).from()).isEqualTo(TODAY.minusDays(29));
        assertThat(of("LAST_90_DAYS", null, null).from()).isEqualTo(TODAY.minusDays(89));
    }

    @Test
    void theInstantsCoverWholeColomboDays() {
        ReportPeriod period = of("CUSTOM", LocalDate.of(2030, 3, 1), LocalDate.of(2030, 3, 1));
        assertThat(period.start()).isEqualTo(Instant.parse("2030-02-28T18:30:00Z"));
        assertThat(period.endExclusive()).isEqualTo(Instant.parse("2030-03-01T18:30:00Z"));
    }

    @Test
    void badInputNamesTheField() {
        refused("range", "Unknown", "LAST_YEAR", null, null);
        refused("range", "NotNull", null, null, null);
        refused("from", "NotNull", "CUSTOM", null, TODAY);
        refused("to", "NotNull", "CUSTOM", TODAY, null);
        refused("to", "DateOrder", "CUSTOM", TODAY, TODAY.minusDays(1));
        refused("from", "Null", "LAST_7_DAYS", TODAY, null);
        refused("from", "Size", "CUSTOM", LocalDate.of(1000, 1, 1), TODAY);
    }
}
