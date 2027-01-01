package com.zettab.ahms.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.money.Money;
import com.zettab.ahms.support.PostgresIntegrationTest;
import com.zettab.ahms.settings.TestSettings;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** AHMS-255: ChargeService follows the admin's settings for what a non-paying patient is charged. */
@Import(NonPayingChargeSettingsIT.Prices.class)
class NonPayingChargeSettingsIT extends PostgresIntegrationTest {

    private static final String KEY_PREFIX = "money.non_paying_charges_";

    /** Only the price list is stubbed: the policy under test is the real one. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Prices {
        @Bean
        @Primary   // over the price list: these tests choose their own prices
        PriceLookup priceLookup() {
            return (item, on) -> Optional.of(Money.of("100.00"));
        }
    }

    @Autowired
    ChargeService charges;

    @Autowired
    SettingsService settings;

    @Autowired
    JdbcTemplate jdbc;

    private String changed;

    @AfterEach
    void unset() {
        if (changed != null) {
            TestSettings.set(jdbc, settings, changed, null);
            changed = null;
        }
    }

    @ParameterizedTest
    @EnumSource(value = ChargeKind.class, mode = EnumSource.Mode.EXCLUDE, names = "CONSULTATION")
    void aKindIsChargedToANonPayingPatientOnlyWhenItsSettingSaysYes(ChargeKind kind) {
        assertThat(charges.emit(nonPaying(kind))).as("unset").isEmpty();

        set(kind, "NO");
        assertThat(charges.emit(nonPaying(kind))).as("NO").isEmpty();

        set(kind, "YES");
        assertThat(charges.emit(nonPaying(kind))).as("YES").isPresent();
    }

    /** Q10: consultation is free, so there is no setting that could make it chargeable. */
    @ParameterizedTest
    @EnumSource(value = ChargeKind.class, names = "CONSULTATION")
    void aConsultationStaysFreeForANonPayingPatient(ChargeKind kind) {
        assertThat(charges.emit(nonPaying(kind))).isEmpty();
    }

    private void set(ChargeKind kind, String value) {
        changed = KEY_PREFIX + kind.name().toLowerCase(java.util.Locale.ROOT);
        TestSettings.set(jdbc, settings, changed, value);
    }

    private static ChargeRequest nonPaying(ChargeKind kind) {
        String key = UUID.randomUUID().toString();
        return new ChargeRequest(1L, 10L, null, PayerType.NON_PAYING, "billing-it", key, key, kind, "Item",
            BigDecimal.ONE, 1L, LocalDate.of(2026, 1, 1), false, "billing-it");
    }
}
