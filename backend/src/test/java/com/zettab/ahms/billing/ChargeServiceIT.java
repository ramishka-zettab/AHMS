package com.zettab.ahms.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.money.Money;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(ChargeServiceIT.Stubs.class)
class ChargeServiceIT extends PostgresIntegrationTest {

    static final long ITEM = 7L;
    static final long CENT_ITEM = 8L;   // costs 0.55, so half a unit would be 0.275
    static final LocalDate OLD_PRICE_DAY = LocalDate.of(2026, 1, 1);
    static final LocalDate NEW_PRICE_DAY = LocalDate.of(2026, 7, 1);
    static final Set<ChargeKind> CHARGEABLE_FOR_NON_PAYING = EnumSet.noneOf(ChargeKind.class);

    /** Stands in for the price list and settings modules: item 7 costs 100.00 until 1 July 2026, then 120.00. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Stubs {
        @Bean
        @Primary   // over the price list: these tests choose their own prices
        PriceLookup priceLookup() {
            return (item, on) -> item == CENT_ITEM ? Optional.of(Money.of("0.55"))
                : item != ITEM ? Optional.empty()
                : on.isBefore(LocalDate.of(2026, 1, 1)) ? Optional.empty()
                : Optional.of(Money.of(on.isBefore(NEW_PRICE_DAY) ? "100.00" : "120.00"));
        }

        @Bean
        @Primary   // over the settings-backed bean: these tests choose the chargeable kinds themselves
        NonPayingChargePolicy nonPayingChargePolicy() {
            return CHARGEABLE_FOR_NON_PAYING::contains;
        }
    }

    @Autowired
    ChargeService charges;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void resetPolicy() {
        CHARGEABLE_FOR_NON_PAYING.clear();
    }

    private static ChargeRequest request(String key) {
        return new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "dispense-" + key, key,
            ChargeKind.PHARMACY, "Paracetamol", new BigDecimal("2"), ITEM, OLD_PRICE_DAY, false, "charge-it");
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private long rowsWithKey(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM billing.charge WHERE idempotency_key = ?", Long.class, key);
    }

    @Test
    void emittingTwiceWithTheSameKeyGivesOneRowAndTheSameCharge() {
        String key = key();
        Charge first = charges.emit(request(key)).orElseThrow();
        Charge second = charges.emit(request(key)).orElseThrow();

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(rowsWithKey(key)).isEqualTo(1);
        assertThat(first.amount()).isEqualTo(Money.of("200.00"));
        assertThat(first.unitPrice()).isEqualTo(Money.of("100.00"));
        assertThat(first.status()).isEqualTo(ChargeStatus.UNBILLED);
    }

    @Test
    void theSameKeyFromAnotherSourceIsAConflictNotASecondCharge() {
        String key = key();
        charges.emit(request(key));
        ChargeRequest other = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "therapy", "session-9", key,
            ChargeKind.PHARMACY, "Paracetamol", new BigDecimal("2"), ITEM, OLD_PRICE_DAY, false, "charge-it");

        assertThatThrownBy(() -> charges.emit(other)).isInstanceOf(ChargeConflictException.class);
        assertThat(rowsWithKey(key)).isEqualTo(1);
    }

    @Test
    void theSameKeyAndSourceWithDifferentContentIsAConflict() {
        String key = key();
        charges.emit(request(key));
        ChargeRequest changed = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "dispense-" + key, key,
            ChargeKind.PHARMACY, "Paracetamol", new BigDecimal("3"), ITEM, OLD_PRICE_DAY, false, "charge-it");

        assertThatThrownBy(() -> charges.emit(changed)).isInstanceOf(ChargeConflictException.class);
        assertThat(rowsWithKey(key)).isEqualTo(1);
    }

    @Test
    void concurrentEmitsWithOneKeyMakeOneCharge() throws Exception {
        String key = key();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Optional<Charge>>> results = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                results.add(pool.submit(() -> charges.emit(request(key))));
            }
            Set<Long> ids = new java.util.HashSet<>();
            for (Future<Optional<Charge>> f : results) {
                ids.add(f.get().orElseThrow().id());
            }
            assertThat(ids).hasSize(1);
            assertThat(rowsWithKey(key)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void priceComesFromThePriceListOnTheServiceDate() {
        ChargeRequest later = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "d-new", key(),
            ChargeKind.PHARMACY, "Paracetamol", BigDecimal.ONE, ITEM, NEW_PRICE_DAY, false, "charge-it");
        assertThat(charges.emit(later).orElseThrow().unitPrice()).isEqualTo(Money.of("120.00"));
        assertThat(charges.emit(request(key())).orElseThrow().unitPrice()).isEqualTo(Money.of("100.00"));
    }

    @Test
    void anItemWithoutAPriceIsRefusedAndNothingIsStored() {
        String key = key();
        ChargeRequest noPrice = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "d-x", key,
            ChargeKind.PHARMACY, "Unknown", BigDecimal.ONE, 999L, OLD_PRICE_DAY, false, "charge-it");

        assertThatThrownBy(() -> charges.emit(noPrice)).isInstanceOf(InvalidInputException.class);
        assertThat(rowsWithKey(key)).isZero();
    }

    @Test
    void aQuantityThatMakesPartOfACentIsRefusedInsteadOfRounded() {
        ChargeRequest part = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "d-p", key(),
            ChargeKind.PHARMACY, "Syrup", new BigDecimal("0.0015"), ITEM, OLD_PRICE_DAY, false, "charge-it");
        ChargeRequest fraction = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "d-f", key(),
            ChargeKind.PHARMACY, "Syrup", new BigDecimal("0.5"), CENT_ITEM, OLD_PRICE_DAY, false, "charge-it");

        assertThatThrownBy(() -> charges.emit(part)).isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> charges.emit(fraction)).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void incompleteRequestsAreRefused() {
        ChargeRequest noKey = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "d", " ",
            ChargeKind.PHARMACY, "x", BigDecimal.ONE, ITEM, OLD_PRICE_DAY, false, "charge-it");
        ChargeRequest zero = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "d", key(),
            ChargeKind.PHARMACY, "x", BigDecimal.ZERO, ITEM, OLD_PRICE_DAY, false, "charge-it");
        ChargeRequest noPayer = new ChargeRequest(1L, 10L, null, null, "pharmacy", "d", key(),
            ChargeKind.PHARMACY, "x", BigDecimal.ONE, ITEM, OLD_PRICE_DAY, false, "charge-it");

        assertThatThrownBy(() -> charges.emit(noKey)).isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> charges.emit(zero)).isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> charges.emit(noPayer)).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void aNonPayingPatientIsNotChargedUnlessThePolicyAllowsThatKind() {
        String key = key();
        ChargeRequest nonPaying = new ChargeRequest(2L, null, 20L, PayerType.NON_PAYING, "pharmacy", "d-np", key,
            ChargeKind.PHARMACY, "Paracetamol", BigDecimal.ONE, ITEM, OLD_PRICE_DAY, false, "charge-it");

        assertThat(charges.emit(nonPaying)).isEmpty();
        assertThat(rowsWithKey(key)).isZero();

        CHARGEABLE_FOR_NON_PAYING.add(ChargeKind.PHARMACY);
        Optional<Charge> charged = charges.emit(nonPaying);
        assertThat(charged).isPresent();
        assertThat(charged.get().payerType()).isEqualTo(PayerType.NON_PAYING);
        assertThat(charged.get().admissionId()).isEqualTo(20L);
    }

    @Test
    void aNonPayingConsultationStaysFreeWhenOnlyPharmacyIsChargeable() {
        CHARGEABLE_FOR_NON_PAYING.add(ChargeKind.PHARMACY);
        ChargeRequest consult = new ChargeRequest(2L, 30L, null, PayerType.NON_PAYING, "opd", "visit-30", key(),
            ChargeKind.CONSULTATION, "Consultation", BigDecimal.ONE, ITEM, OLD_PRICE_DAY, false, "charge-it");

        assertThat(charges.emit(consult)).isEmpty();
    }

    @Test
    void reversingAddsANegativeRowMarksTheOriginalAndDeletesNothing() {
        Charge original = charges.emit(request(key())).orElseThrow();

        Charge reversal = charges.reverse(original.id(), "Dispensed in error", "charge-it");

        assertThat(reversal.reversesChargeId()).isEqualTo(original.id());
        assertThat(reversal.amount()).isEqualTo(Money.of("-200.00"));
        assertThat(reversal.status()).isEqualTo(ChargeStatus.REVERSED);
        assertThat(reversal.reversalReason()).isEqualTo("Dispensed in error");
        assertThat(jdbc.queryForObject("SELECT status FROM billing.charge WHERE id = ?", String.class, original.id()))
            .isEqualTo("REVERSED");
        assertThat(jdbc.queryForObject("SELECT sum(amount) FROM billing.charge WHERE id IN (?, ?)",
            BigDecimal.class, original.id(), reversal.id())).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM audit.audit_event WHERE action = 'CHARGE_REVERSED' AND entity_id = ?",
            Long.class, String.valueOf(original.id()))).isEqualTo(1);
    }

    @Test
    void reversingTwiceReturnsTheSameReversal() {
        Charge original = charges.emit(request(key())).orElseThrow();
        Charge first = charges.reverse(original.id(), "Error", "charge-it");
        Charge second = charges.reverse(original.id(), "Error again", "charge-it");

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing.charge WHERE reverses_charge_id = ?",
            Long.class, original.id())).isEqualTo(1);
    }

    @Test
    void aReversedChargeCanBeEmittedAgainOnlyUnderANewKeyAndRetriesStillReturnTheOriginal() {
        String key = key();
        Charge original = charges.emit(request(key)).orElseThrow();
        charges.reverse(original.id(), "Error", "charge-it");

        assertThat(charges.emit(request(key)).orElseThrow().id()).isEqualTo(original.id());
    }

    @Test
    void anInvoicedChargeCannotBeReversedAndAReversalCannotBeReversed() {
        Charge invoiced = charges.emit(request(key())).orElseThrow();
        jdbc.update("UPDATE billing.charge SET status = 'INVOICED', invoice_id = 1 WHERE id = ?", invoiced.id());
        assertThatThrownBy(() -> charges.reverse(invoiced.id(), "Late", "charge-it"))
            .isInstanceOf(ChargeConflictException.class);

        Charge reversal = charges.reverse(charges.emit(request(key())).orElseThrow().id(), "Error", "charge-it");
        assertThatThrownBy(() -> charges.reverse(reversal.id(), "Undo", "charge-it"))
            .isInstanceOf(ChargeConflictException.class);
    }

    @Test
    void reversalNeedsAReasonAndAKnownCharge() {
        Charge original = charges.emit(request(key())).orElseThrow();

        assertThatThrownBy(() -> charges.reverse(original.id(), " ", "charge-it"))
            .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> charges.reverse(original.id(), "Error", null))
            .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> charges.reverse(-1L, "Error", "charge-it"))
            .isInstanceOf(ChargeNotFoundException.class);
    }

    @Test
    void aChargeWithTheLongestDescriptionCanStillBeReversed() {
        ChargeRequest longText = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "d-long", key(),
            ChargeKind.PHARMACY, "x".repeat(500), BigDecimal.ONE, ITEM, OLD_PRICE_DAY, false, "charge-it");
        Charge original = charges.emit(longText).orElseThrow();

        Charge reversal = charges.reverse(original.id(), "Error", "charge-it");

        assertThat(reversal.description()).hasSize(500).startsWith("Reversal: ");
    }

    @Test
    void theKeyPrefixUsedForReversalsIsReservedSoReverseCannotClash() {
        ChargeRequest clash = new ChargeRequest(1L, 10L, null, PayerType.PAYING, "pharmacy", "d-clash",
            "reversal-of-5", ChargeKind.PHARMACY, "x", BigDecimal.ONE, ITEM, OLD_PRICE_DAY, false, "charge-it");

        assertThatThrownBy(() -> charges.emit(clash)).isInstanceOf(InvalidInputException.class);
    }
}
