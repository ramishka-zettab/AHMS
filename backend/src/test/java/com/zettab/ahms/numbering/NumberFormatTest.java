package com.zettab.ahms.numbering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** AHMS-149: format pattern rules and rendering. */
class NumberFormatTest {

    @Test
    void rendersThePatientNumberWithSixDigits() {
        assertThat(NumberFormat.parse("PID{NNNNNN}", ResetRule.NEVER).render(1, 2027, null)).isEqualTo("PID000001");
    }

    @Test
    void rendersTheYearAndPadsTheCounter() {
        NumberFormat invoice = NumberFormat.parse("INV-{YYYY}-{NNNNNN}", ResetRule.YEARLY);
        assertThat(invoice.render(42, 2027, null)).isEqualTo("INV-2027-000042");
    }

    @Test
    void aCounterLongerThanItsWidthIsNeverCutOff() {
        NumberFormat token = NumberFormat.parse("A-{NNN}", ResetRule.DAILY);
        assertThat(token.render(7, 2027, null)).isEqualTo("A-007");
        assertThat(token.render(1234, 2027, null)).isEqualTo("A-1234");
    }

    @Test
    void rendersTheDeviceShortName() {
        NumberFormat temp = NumberFormat.parse("TMP-{DEVICE}-{NNNN}", ResetRule.NEVER);
        assertThat(temp.needsDevice()).isTrue();
        assertThat(temp.render(1, 2027, "REC1")).isEqualTo("TMP-REC1-0001");
    }

    @Test
    void aDeviceFormatNeedsADeviceAndAnOddDeviceNameIsRefused() {
        NumberFormat temp = NumberFormat.parse("TMP-{DEVICE}-{NNNN}", ResetRule.NEVER);
        assertThatThrownBy(() -> temp.render(1, 2027, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> temp.render(1, 2027, "rec 1")).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "PID,                     NEVER",    // no counter
        "PID{NN},                 NEVER",    // counter too short
        "PID{NNNNNNNNNNNNN},      NEVER",    // counter too long
        "{NNN}-{NNN},             NEVER",    // two counters
        "X{FOO}{NNN},             NEVER",    // unknown token
        "X{YYYY,                  NEVER",    // unbalanced brace
        "X}{NNN},                 NEVER",    // stray brace
        "X<{NNN},                 NEVER",    // character outside the allowed set
        "INV-{NNNNNN},            YEARLY",   // yearly reset without the year would repeat numbers
        "X-{YYYY}-{NNN},          NEVER",    // a year with no reset is allowed: see below
    })
    void badFormatsAreRefusedWithAFieldIssue(String format, ResetRule reset) {
        if (format.equals("X-{YYYY}-{NNN}")) {
            NumberFormat.parse(format, reset); // allowed
            return;
        }
        assertThatThrownBy(() -> NumberFormat.parse(format, reset))
            .isInstanceOfSatisfying(InvalidInputException.class, e -> assertThat(e.issues())
                .extracting(FieldIssue::field).containsExactly("format"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void aBlankFormatIsRefused(String format) {
        assertThatThrownBy(() -> NumberFormat.parse(format, ResetRule.NEVER)).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void aFormatLongerThanSixtyCharactersIsRefused() {
        assertThatThrownBy(() -> NumberFormat.parse("A".repeat(60) + "{NNN}", ResetRule.NEVER))
            .isInstanceOf(InvalidInputException.class);
    }
}
