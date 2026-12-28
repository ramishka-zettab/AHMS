package com.zettab.ahms.settings;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.shared.error.InvalidInputException;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** AHMS-144: one plain stored form per value, and a message key (never the value) for a refused one. */
class SettingValueTest {

    private static SettingDefinition of(SettingType type, String min, String max, String unit, String... choices) {
        return new SettingDefinition("it.key", type, min == null ? null : new BigDecimal(min),
            max == null ? null : new BigDecimal(max), unit, List.of(choices));
    }

    private static String ok(SettingDefinition definition, String value) {
        return SettingValue.normalise(definition, value);
    }

    private static void refused(SettingDefinition definition, String value, String code) {
        try {
            SettingValue.normalise(definition, value);
            throw new AssertionError("accepted");
        } catch (InvalidInputException e) {
            assertThat(e.issues()).hasSize(1);
            assertThat(e.issues().get(0).field()).isEqualTo("it.key");
            assertThat(e.issues().get(0).messageKey()).isEqualTo("validation." + code);
        }
    }

    @Test
    void aBlankValueIsRefused() {
        SettingDefinition text = of(SettingType.TEXT, "1", "5", null);
        refused(text, null, "NotBlank");
        refused(text, "", "NotBlank");
        refused(text, "   ", "NotBlank");
    }

    @Test
    void textIsTrimmedAndBoundedByLength() {
        SettingDefinition text = of(SettingType.TEXT, "2", "5", null);
        assertThat(ok(text, "  abc ")).isEqualTo("abc");
        refused(text, "a", "TooShort");
        refused(text, "abcdef", "Size");
        refused(of(SettingType.TEXT, null, null, null), "a".repeat(1001), "Size");
        refused(text, "a\u0000b", "invalid");
    }

    @Test
    void anEmailMustLookLikeOne() {
        SettingDefinition email = of(SettingType.EMAIL, "3", "254", null);
        assertThat(ok(email, " a@example.test ")).isEqualTo("a@example.test");
        refused(email, "a@example", "Email");
        refused(email, "nobody", "Email");
        refused(email, "a@", "TooShort");
        refused(email, "a".repeat(250) + "@example.test", "Size");
    }

    @Test
    void aWholeNumberIsBoundedByValue() {
        SettingDefinition number = of(SettingType.INTEGER, "0", "100", null);
        assertThat(ok(number, " 007 ")).isEqualTo("7");
        assertThat(ok(number, "0")).isEqualTo("0");
        refused(number, "101", "Range");
        refused(number, "-1", "Range");
        refused(number, "1.5", "SettingNumber");
        refused(number, "1e2", "SettingNumber");
        refused(number, "ten", "SettingNumber");
    }

    @Test
    void aDecimalIsStoredInOnePlainForm() {
        SettingDefinition percent = of(SettingType.DECIMAL, "0", "100", "PERCENT");
        assertThat(ok(percent, "10.50")).isEqualTo("10.5");
        assertThat(ok(percent, "100.000")).isEqualTo("100");
        assertThat(ok(percent, "0.00")).isEqualTo("0");
        refused(percent, "100.01", "Range");
        refused(percent, "1,5", "SettingNumber");
        refused(percent, ".5", "SettingNumber");
        refused(percent, "1e1", "SettingNumber");
        refused(percent, "NaN", "SettingNumber");
    }

    @Test
    void moneyHasAtMostTwoDecimals() {
        SettingDefinition money = of(SettingType.DECIMAL, "0", "10000000", "MONEY");
        assertThat(ok(money, "12.500")).isEqualTo("12.5");
        assertThat(ok(money, "10000000")).isEqualTo("10000000");
        refused(money, "1.005", "SettingNumber");
    }

    @Test
    void aChoiceMustBeOneOfTheList() {
        SettingDefinition choice = of(SettingType.CHOICE, null, null, null, "ALL", "OPTIONAL");
        assertThat(ok(choice, " ALL ")).isEqualTo("ALL");
        refused(choice, "all", "UnknownCode");
        refused(choice, "ALL,OPTIONAL", "UnknownCode");
    }

    @Test
    void timesAreAscendingWithoutRepeats() {
        SettingDefinition times = of(SettingType.TIME_LIST, "1", "3", null);
        assertThat(ok(times, " 06:00, 14:30 ,22:00 ")).isEqualTo("06:00,14:30,22:00");
        refused(times, "6:00", "SettingTimes");
        refused(times, "24:00", "SettingTimes");
        refused(times, "06:60", "SettingTimes");
        refused(times, "10:00,06:00", "SettingTimes");
        refused(times, "06:00,06:00", "SettingTimes");
        refused(times, "06:00,", "SettingTimes");
        refused(times, ",", "SettingTimes");
        refused(times, "01:00,02:00,03:00,04:00", "Size");
    }

    @Test
    void aDocumentCannotBeSetYet() {
        SettingDefinition document = of(SettingType.DOCUMENT, null, null, null);
        refused(document, "file-1", "SettingNotEditable");
        refused(document, "", "SettingNotEditable");
    }
}
