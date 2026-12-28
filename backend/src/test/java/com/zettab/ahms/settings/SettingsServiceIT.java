package com.zettab.ahms.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-144: what other modules read. Only the value in force, fresh as soon as a change commits. */
class SettingsServiceIT extends SettingsItSupport {

    @Autowired
    SettingsAdminService admin;

    @Autowired
    TransactionTemplate tx;

    private void set(String key, String value, String user) {
        admin.change(List.of(new SettingChange(key, value, version(key))), user, "127.0.0.1");
    }

    private Optional<BigDecimal> taxRate() {
        return settings.decimal(SettingKeys.MONEY_TAX_RATE);
    }

    private Optional<BigDecimal> taxRateOnAnotherThread() throws Exception {
        return CompletableFuture.supplyAsync(this::taxRate).get(10, TimeUnit.SECONDS);
    }

    @Test
    void valuesAreReadByType() {
        assertThat(settings.text(SettingKeys.MONEY_CURRENCY)).contains("LKR");
        assertThat(settings.integer(SettingKeys.SECURITY_IDLE_TIMEOUT)).contains(15);
        assertThat(taxRate()).contains(new BigDecimal("0"));
        assertThat(settings.times(SettingKeys.WARD_MEAL_TIMES)).isEmpty();
        assertThat(settings.integer(SettingKeys.SECURITY_LOCKOUT_ATTEMPTS)).isEmpty();
    }

    @Test
    void anUnknownKeyOrTheWrongTypeIsAProgrammingError() {
        assertThatThrownBy(() -> settings.text("no.such_key")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> settings.integer(SettingKeys.MONEY_CURRENCY))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> settings.decimal(SettingKeys.SECURITY_IDLE_TIMEOUT))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPendingClinicalValueIsNotInForceUntilApproved() {
        assertThat(settings.times(SettingKeys.WARD_ROUND_TIMES)).isEmpty();
        assertThat(settings.integer(SettingKeys.WARD_VITALS_INTERVAL)).isEmpty();
        admin.approve(SettingKeys.WARD_ROUND_TIMES, version(SettingKeys.WARD_ROUND_TIMES), newUser(), "127.0.0.1");
        assertThat(settings.times(SettingKeys.WARD_ROUND_TIMES)).hasValueSatisfying(times ->
            assertThat(times).startsWith(LocalTime.of(6, 0)).hasSize(5));
    }

    @Test
    void aChangeIsSeenOnlyOnceItCommitsAndThenAtOnce() {
        String user = newUser();
        assertThat(taxRate()).contains(new BigDecimal("0"));   // now cached
        tx.executeWithoutResult(status -> {
            set(SettingKeys.MONEY_TAX_RATE, "5", user);
            try {
                assertThat(taxRateOnAnotherThread()).contains(new BigDecimal("0"));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        assertThat(taxRate()).contains(new BigDecimal("5"));
    }

    @Test
    void aRolledBackChangeLeavesTheOldValueEvenIfItWasReadInsideTheTransaction() {
        String user = newUser();
        settings.dropCacheAfterCommit();   // nothing cached: the read below must not fill the cache
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            set(SettingKeys.MONEY_TAX_RATE, "9", user);
            taxRate();
            try {
                assertThat(taxRateOnAnotherThread()).contains(new BigDecimal("0"));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        assertThat(taxRate()).contains(new BigDecimal("0"));
        assertThat(auditRows(user)).isEmpty();
    }
}
