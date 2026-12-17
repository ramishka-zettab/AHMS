package com.zettab.ahms.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void alwaysHasScaleTwo() {
        assertThat(Money.of("10").amount()).isEqualByComparingTo("10.00");
        assertThat(Money.of("10").amount().scale()).isEqualTo(2);
        assertThat(Money.of(new BigDecimal("1.5")).amount().scale()).isEqualTo(2);
    }

    @Test
    void refusesToRoundSilently() {
        assertThatThrownBy(() -> Money.of("10.005")).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void refusesWhatTheDatabaseColumnCannotHold() {
        assertThat(Money.of("999999999999.99")).isEqualTo(Money.of("999999999999.99"));   // 12 + 2 digits: fits numeric(14,2)
        assertThatThrownBy(() -> Money.of("1000000000000.00")).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Money.of("-1000000000000.00")).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void refusesAbsurdExponentsQuickly() {
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2), () ->
            assertThatThrownBy(() -> Money.of("1E+999999999")).isInstanceOf(ArithmeticException.class));
    }

    @Test
    void refusesAHugeExponentWithoutBuildingTheNumber() {
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2), () -> {
            assertThatThrownBy(() -> Money.of("1E+500000000")).isInstanceOf(ArithmeticException.class);
            assertThatThrownBy(() -> Money.of("0E+500000000")).isInstanceOf(ArithmeticException.class);
        });
    }

    @Test
    void sameValueIsEqualWhateverTheInputScale() {
        assertThat(Money.of("1.5")).isEqualTo(Money.of("1.50"));
        assertThat(Money.of("1.5").hashCode()).isEqualTo(Money.of("1.50").hashCode());
    }

    @Test
    void addsAndSubtractsExactly() {
        assertThat(Money.of("0.10").add(Money.of("0.20"))).isEqualTo(Money.of("0.30"));
        assertThat(Money.of("5.00").subtract(Money.of("7.25"))).isEqualTo(Money.of("-2.25"));
    }

    @Test
    void comparesAndReportsSign() {
        assertThat(Money.of("2").compareTo(Money.of("3"))).isNegative();
        assertThat(Money.of("-0.01").isNegative()).isTrue();
        assertThat(Money.zero().isNegative()).isFalse();
        assertThat(Money.zero()).isEqualTo(Money.of("0.00"));
        assertThat(Money.of("4").negate()).isEqualTo(Money.of("-4"));
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> Money.of((BigDecimal) null)).isInstanceOf(NullPointerException.class);
    }
}
