package com.zettab.ahms.pharmacy;

import static com.zettab.ahms.pharmacy.StockTestData.FAR;
import static com.zettab.ahms.pharmacy.StockTestData.code;
import static com.zettab.ahms.pharmacy.StockTestData.lot;
import static com.zettab.ahms.pharmacy.StockTestData.posting;
import static com.zettab.ahms.pharmacy.StockTestData.receipt;
import static com.zettab.ahms.pharmacy.StockTestData.take;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.zettab.ahms.pharmacy.StockRefusedException.Reason;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingOverrides;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.support.MutableClock;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The ledger service against a real database (AHMS-75), with synthetic data only. */
class StockServiceIT extends PostgresIntegrationTest {

    /** 10:00 on 2030-03-10 in Colombo. */
    private static final Instant NOW = Instant.parse("2030-03-10T04:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2030, 3, 10);

    @Autowired
    private StockService stock;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MutableClock clock;

    @Autowired
    private SettingsService settings;

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private long item() {
        return StockTestData.item(jdbc);
    }

    /** Receives into PH and returns the lot id. */
    private long stocked(long item, String lotNo, LocalDate expiry, String grams) {
        return stock.post(posting(receipt(item, lotNo, expiry, grams))).get(0).lotId();
    }

    private BigDecimal onHand(long lotId) {
        return jdbc.queryForObject("SELECT on_hand FROM pharmacy.stock_balance WHERE lot_id = ?", BigDecimal.class,
            lotId);
    }

    private BigDecimal average(long item, String location) {
        return jdbc.queryForObject("SELECT average_cost FROM pharmacy.stock_cost WHERE item_id = ? "
            + "AND location_code = ?", BigDecimal.class, item, location);
    }

    private int ledgerRows(long item) {
        return jdbc.queryForObject("SELECT count(*) FROM pharmacy.stock_ledger s JOIN pharmacy.lot l "
            + "ON l.id = s.lot_id WHERE l.item_id = ?", Integer.class, item);
    }

    private void refused(Reason reason, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(StockRefusedException.class,
            e -> assertThat(e.reason()).isEqualTo(reason));
    }

    private void invalid(String field, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(InvalidInputException.class,
            e -> assertThat(e.issues()).extracting(i -> i.field()).contains(field));
    }

    private List<PostedMovement> undo(String refId, Long... ledgerIds) {
        return stock.reverse(List.of(ledgerIds), "TEST", refId, "tester");
    }

    private void setState(long lotId, LotState state) {
        jdbc.update("UPDATE pharmacy.lot SET state = ? WHERE id = ?", state.name(), lotId);
    }

    // --- posting

    @Test
    void aReceiptInAnotherUnitLandsInTheBaseUnitAndASecondOneJoinsTheLot() {
        long item = item();
        PostedMovement first = stock.post(posting(StockLine.intoLot(MovementType.RECEIPT, lot(item, "abc", FAR),
            new BigDecimal("2"), "KG", null))).get(0);
        assertThat(first.baseQty()).isEqualByComparingTo("2000");

        assertThat(stocked(item, "ABC", FAR, "5")).isEqualTo(first.lotId());
        assertThat(onHand(first.lotId())).isEqualByComparingTo("2005");
        assertThat(jdbc.queryForObject("SELECT source_type FROM pharmacy.lot WHERE id = ?", String.class,
            first.lotId())).isEqualTo("TEST");
    }

    @Test
    void theMovementTypesAreTheOnesTheLedgerAccepts() {
        String check = jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
            + "WHERE conname = 'stock_ledger_movement_type'", String.class);
        for (MovementType type : MovementType.values()) {
            assertThat(check).contains("'" + type.name() + "'");
        }
        assertThat(check.split("'::character varying", -1)).hasSize(MovementType.values().length + 1);
    }

    @Test
    void badInputIsRefusedByField() {
        long item = item();
        long lot = stocked(item, "L1", FAR, "10");
        invalid("lines[0].qty", () -> stock.post(posting(take(MovementType.DISPENSE, lot, "1"))));
        invalid("lines[0].qty", () -> stock.post(posting(take(MovementType.DISPENSE, lot, "0"))));
        invalid("lines[0].qty", () -> stock.post(posting(take(MovementType.DISPENSE, lot, "-0.0001"))));
        invalid("lines[0].unitCode", () -> stock.post(posting(
            StockLine.ofLot(MovementType.DISPENSE, lot, BigDecimal.ONE.negate(), "ML"))));
        invalid("lines[0].lotId", () -> stock.post(posting(take(MovementType.DISPENSE, Long.MAX_VALUE, "-1"))));
        invalid("lines[0].unitCost", () -> stock.post(posting(new StockLine(MovementType.DISPENSE, lot, null,
            BigDecimal.ONE.negate(), "G", BigDecimal.ONE))));
        invalid("lines[0].lotId", () -> stock.post(posting(new StockLine(MovementType.RECEIPT, null, null,
            BigDecimal.ONE, "G", null))));
        invalid("lines[0].lot.itemId", () -> stock.post(posting(receipt(Long.MAX_VALUE, "L1", FAR, "1"))));
        invalid("lines[0].lot.locationCode", () -> stock.post(posting(StockLine.intoLot(MovementType.RECEIPT,
            new NewLot(item, "NOWHERE", "L1", FAR, LotState.AVAILABLE), BigDecimal.ONE, "G", null))));
        invalid("lines[0].lot.lotNo", () -> stock.post(posting(receipt(item, " ", FAR, "1"))));
        invalid("idempotencyKey", () -> stock.post(posting("reversal-of-1", take(MovementType.DISPENSE, lot, "-1"))));
        invalid("lines", () -> stock.post(posting()));
        invalid("userId", () -> stock.post(new StockPosting(code(), "TEST", "1", " ", null,
            List.of(take(MovementType.DISPENSE, lot, "-1")))));
        assertThat(onHand(lot)).isEqualByComparingTo("10");
    }

    @Test
    void aPostingIsAllOrNothingAlsoForTheCallersTransaction() {
        long item = item();
        long lot = stocked(item, "L1", FAR, "10");

        refused(Reason.INSUFFICIENT, () -> stock.post(posting(
            take(MovementType.DISPENSE, lot, "-6"), take(MovementType.DISPENSE, lot, "-6"))));
        assertThat(onHand(lot)).isEqualByComparingTo("10");
        assertThat(ledgerRows(item)).isEqualTo(1);

        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            stock.post(posting(take(MovementType.DISPENSE, lot, "-4")));
        });
        assertThat(onHand(lot)).isEqualByComparingTo("10");
    }

    // --- expiry and state

    @Test
    void onlyAUsableLotCanBeTakenIntoUseAndThereIsNoOverride() {
        clock.set(NOW);
        long item = item();
        long expired = stocked(item, "OLD", TODAY.minusDays(1), "100");
        long blocked = stocked(item, "BLOCKED", FAR, "100");
        setState(blocked, LotState.BLOCKED);
        long quarantined = stocked(item, "QUARANTINE", FAR, "100");
        setState(quarantined, LotState.QUARANTINE);
        long rejected = stocked(item, "REJECTED", FAR, "100");
        setState(rejected, LotState.REJECTED);

        for (MovementType type : List.of(MovementType.DISPENSE, MovementType.SALE, MovementType.MAR_USE,
            MovementType.TRANSFER_OUT, MovementType.PRODUCTION_CONSUME, MovementType.WARD_ISSUE,
            MovementType.WARD_RETURN)) {
            refused(Reason.EXPIRED, () -> stock.post(posting(take(type, expired, "-1"))));
            for (long lot : new long[] {blocked, quarantined, rejected}) {
                refused(Reason.NOT_AVAILABLE, () -> stock.post(posting(take(type, lot, "-1"))));
            }
        }
        for (MovementType type : List.of(MovementType.WRITE_OFF, MovementType.SUPPLIER_RETURN,
            MovementType.COUNT_ADJUSTMENT)) {
            stock.post(posting(take(type, expired, "-1")));
            stock.post(posting(take(type, blocked, "-1")));
        }
        assertThat(onHand(expired)).isEqualByComparingTo("97");
    }

    @Test
    void aLotIsUsableThroughItsExpiryDayInColomboAndAnOfflineActionKeepsItsOwnDay() {
        clock.set(NOW);
        long lot = stocked(item(), "L1", TODAY, "10");
        clock.set(Instant.parse("2030-03-10T18:29:00Z"));       // 23:59 on the 10th in Colombo
        stock.post(posting(take(MovementType.DISPENSE, lot, "-1")));

        clock.set(Instant.parse("2030-03-10T18:30:00Z"));       // midnight: the 11th
        refused(Reason.EXPIRED, () -> stock.post(posting(take(MovementType.DISPENSE, lot, "-1"))));
        stock.post(new StockPosting(code(), "TEST", "1", "tester", NOW,
            List.of(take(MovementType.DISPENSE, lot, "-1"))));
        assertThat(onHand(lot)).isEqualByComparingTo("8");
    }

    @Test
    void goodsDoNotJoinALotWithAnotherExpiryOrReleaseUncheckedOnes() {
        long item = item();
        long lot = stocked(item, "L1", FAR, "10");
        refused(Reason.LOT_MISMATCH, () -> stocked(item, "L1", FAR.plusDays(1), "1"));
        refused(Reason.LOT_MISMATCH, () -> stock.post(posting(StockLine.intoLot(MovementType.RECEIPT,
            new NewLot(item, "PH", "L1", FAR, LotState.QUARANTINE), BigDecimal.ONE, "G", null))));
        assertThat(onHand(lot)).isEqualByComparingTo("10");
    }

    // --- average cost

    @Test
    void theAverageCostMovesOnCostedReceiptsAndEachEntryKeepsItsCost() {
        long item = item();
        long lot = stock.post(posting(receipt(item, "L1", FAR, "10", "2"))).get(0).lotId();
        stock.post(posting(StockLine.intoLot(MovementType.RECEIPT, lot(item, "L2", FAR), new BigDecimal("0.03"),
            "KG", new BigDecimal("4000"))));
        assertThat(average(item, "PH")).isEqualByComparingTo("3.5");

        PostedMovement issued = stock.post(posting(take(MovementType.DISPENSE, lot, "-5"))).get(0);
        assertThat(issued.unitCost()).isEqualByComparingTo("3.5");
        PostedMovement gained = stock.post(posting(take(MovementType.COUNT_ADJUSTMENT, lot, "1"))).get(0);
        assertThat(gained.unitCost()).isEqualByComparingTo("3.5");

        PostedMovement uncosted = stock.post(posting(receipt(item, "L1", FAR, "10"))).get(0);
        assertThat(uncosted.unitCost()).isNull();
        assertThat(average(item, "PH")).isEqualByComparingTo("3.5");
        assertThat(jdbc.queryForObject("SELECT unit_cost FROM pharmacy.lot WHERE id = ?", BigDecimal.class, lot))
            .isEqualByComparingTo("2");

        stock.post(posting(StockLine.intoLot(MovementType.RECEIPT,
            new NewLot(item, "S1", "L1", FAR, LotState.AVAILABLE), BigDecimal.TEN, "G", new BigDecimal("9"))));
        assertThat(average(item, "S1")).isEqualByComparingTo("9");
        assertThat(average(item, "PH")).isEqualByComparingTo("3.5");
    }

    // --- retries

    @Test
    void theSameKeyMovesStockOnceAndCannotBeUsedForSomethingElse() {
        clock.set(NOW);
        long item = item();
        long lot = stocked(item, "L1", TODAY, "10");
        String key = code();
        StockPosting dispense = posting(key, take(MovementType.DISPENSE, lot, "-4"));
        List<PostedMovement> first = stock.post(dispense);

        clock.set(Instant.parse("2030-03-12T04:30:00Z"));       // expired since: the retry still gets its answer
        assertThat(stock.post(dispense)).isEqualTo(first);
        assertThat(onHand(lot)).isEqualByComparingTo("6");

        refused(Reason.KEY_REUSED, () -> stock.post(posting(key, take(MovementType.DISPENSE, lot, "-3"))));
        refused(Reason.KEY_REUSED, () -> stock.post(posting(key, take(MovementType.SALE, lot, "-4"))));
        refused(Reason.KEY_REUSED, () -> stock.post(posting(key, take(MovementType.DISPENSE, lot, "-4"),
            take(MovementType.DISPENSE, lot, "-1"))));

        String dated = code();
        stock.post(posting(dated, receipt(item, "L9", FAR, "5", "2")));
        refused(Reason.KEY_REUSED,
            () -> stock.post(posting(dated, receipt(item, "L9", FAR.plusYears(1), "5", "2"))));

        String received = code();
        StockPosting receipt = posting(received, receipt(item, "L2", FAR, "5", "2"));
        assertThat(stock.post(receipt)).isEqualTo(stock.post(receipt));
        refused(Reason.KEY_REUSED, () -> stock.post(posting(received, receipt(item, "L3", FAR, "5", "2"))));
        refused(Reason.KEY_REUSED, () -> stock.post(posting(received, receipt(item, "L2", FAR, "5", "3"))));
        assertThat(ledgerRows(item)).isEqualTo(4);
    }

    // --- picking

    @Test
    void pickTakesTheEarliestValidExpiryFirstAndNeverAnExpiredOrBlockedLot() {
        // The plan's example: CH-2311 has expired; CH-2402 goes before CH-2409.
        clock.set(NOW);
        long item = item();
        stocked(item, "CH-2311", TODAY.minusDays(1), "50");
        long later = stocked(item, "CH-2409", TODAY.plusDays(400), "50");
        long sooner = stocked(item, "CH-2402", TODAY.plusDays(200), "30");
        setState(stocked(item, "HELD", TODAY.plusDays(10), "50"), LotState.BLOCKED);
        setState(stocked(item, "UNCHECKED", TODAY.plusDays(10), "50"), LotState.QUARANTINE);
        long empty = stocked(item, "EMPTY", TODAY.plusDays(10), "5");
        stock.post(posting(take(MovementType.DISPENSE, empty, "-5")));

        Pick pick = stock.pick(item, "PH", new BigDecimal("40"), "G");
        assertThat(pick.baseUnitCode()).isEqualTo("G");
        assertThat(pick.lots()).extracting(PickedLot::lotId).containsExactly(sooner, later);
        assertThat(pick.lots()).extracting(l -> l.qty().intValueExact()).containsExactly(30, 10);
        assertThat(pick.shortfall()).isEqualByComparingTo("0");

        Pick tooMuch = stock.pick(item, "PH", new BigDecimal("0.1"), "KG");
        assertThat(tooMuch.shortfall()).isEqualByComparingTo("20");
        assertThat(stock.pick(item, "S1", BigDecimal.ONE, "G").lots()).isEmpty();
        invalid("qty", () -> stock.pick(item, "PH", BigDecimal.ONE.negate(), "G"));
        invalid("unitCode", () -> stock.pick(item, "PH", BigDecimal.ONE, "ML"));
    }

    @Test
    void equalExpiryPicksTheOlderLotFirst() {
        clock.set(NOW);
        long item = item();
        long older = stocked(item, "A", FAR, "5");
        stocked(item, "B", FAR, "5");
        assertThat(stock.pick(item, "PH", BigDecimal.ONE, "G").lots()).extracting(PickedLot::lotId)
            .containsExactly(older);
    }

    @Test
    void nearExpiryFollowsTheWarningDaysSetting() {
        clock.set(NOW);
        long item = item();
        stocked(item, "EDGE", TODAY.plusDays(90), "1");
        stocked(item, "OUTSIDE", TODAY.plusDays(91), "1");
        assertThat(stock.pick(item, "PH", new BigDecimal("2"), "G").lots()).extracting(PickedLot::nearExpiry)
            .containsExactly(true, false);

        try (SettingOverrides overrides = new SettingOverrides(jdbc, settings)) {
            overrides.set(SettingKeys.LIMITS_EXPIRY_WARNING, "91");
            assertThat(stock.pick(item, "PH", new BigDecimal("2"), "G").lots()).extracting(PickedLot::nearExpiry)
                .containsExactly(true, true);
            overrides.set(SettingKeys.LIMITS_EXPIRY_WARNING, null);     // not set: warn rather than stay silent
            assertThat(stock.pick(item, "PH", new BigDecimal("2"), "G").lots()).extracting(PickedLot::nearExpiry)
                .containsExactly(true, true);
        }
    }

    // --- reversal

    @Test
    void aReversalPutsStockAndAverageBackOnceAndIsAudited() {
        clock.set(NOW);
        long item = item();
        long lot = stock.post(posting(receipt(item, "L1", TODAY, "10", "2"))).get(0).lotId();
        PostedMovement second = stock.post(posting(receipt(item, "L1", TODAY, "10", "4"))).get(0);
        clock.set(Instant.parse("2030-03-12T04:30:00Z"));       // corrections work on an expired lot

        PostedMovement reversal = undo("2", second.ledgerId()).get(0);
        assertThat(reversal.baseQty()).isEqualByComparingTo("-10");
        assertThat(onHand(lot)).isEqualByComparingTo("10");
        assertThat(average(item, "PH")).isEqualByComparingTo("2");
        assertThat(undo("2", second.ledgerId())).containsExactly(reversal);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = "
            + "'STOCK_MOVEMENT_REVERSED' AND entity_id = ?", Integer.class, String.valueOf(second.ledgerId())))
            .isEqualTo(1);

        refused(Reason.NOT_REVERSIBLE, () -> undo("3", reversal.ledgerId()));
        invalid("ledgerId", () -> undo("3", Long.MAX_VALUE));
        invalid("userId", () -> stock.reverse(List.of(second.ledgerId()), "TEST", "3", " "));
    }

    @Test
    void theEntriesOfADocumentAreReversedTogetherOrNotAtAll() {
        long item = item();
        long first = stocked(item, "L1", FAR, "10");
        long second = stocked(item, "L2", FAR, "10");
        List<PostedMovement> taken = stock.post(posting(take(MovementType.DISPENSE, first, "-4"),
            take(MovementType.DISPENSE, second, "-6")));

        refused(Reason.NOT_REVERSIBLE, () -> undo("2", taken.get(0).ledgerId(),
            undo("2", taken.get(1).ledgerId()).get(0).ledgerId()));
        List<PostedMovement> back = undo("2", taken.get(0).ledgerId(), taken.get(1).ledgerId());
        assertThat(back).extracting(PostedMovement::lotId).containsExactly(first, second);
        assertThat(onHand(first)).isEqualByComparingTo("10");
        assertThat(onHand(second)).isEqualByComparingTo("10");
        invalid("ledgerId", () -> undo("3"));
    }

    @Test
    void undoingAWrongReceiptNeverLeavesItsCostBehind() {
        long emptied = item();
        long lot = stock.post(posting(receipt(emptied, "L1", FAR, "10", "2"))).get(0).lotId();
        stock.post(posting(take(MovementType.DISPENSE, lot, "-10")));
        PostedMovement wrong = stock.post(posting(receipt(emptied, "L1", FAR, "10", "200"))).get(0);
        undo("2", wrong.ledgerId());
        assertThat(average(emptied, "PH")).isEqualByComparingTo("2");

        long partlyUsed = item();
        long first = stock.post(posting(receipt(partlyUsed, "L1", FAR, "10", "2"))).get(0).lotId();
        PostedMovement mistake = stock.post(posting(receipt(partlyUsed, "L2", FAR, "10", "200"))).get(0);
        stock.post(posting(take(MovementType.DISPENSE, first, "-5")));
        undo("2", mistake.ledgerId());                       // 5 g left, the sum would go negative
        assertThat(average(partlyUsed, "PH")).isEqualByComparingTo("2");

        long afterUncosted = item();
        stocked(afterUncosted, "L1", FAR, "10");
        PostedMovement costed = stock.post(posting(receipt(afterUncosted, "L2", FAR, "10", "200"))).get(0);
        undo("2", costed.ledgerId());
        assertThat(average(afterUncosted, "PH")).isNull();

        long twice = item();
        long good = stock.post(posting(receipt(twice, "A", FAR, "100", "2"))).get(0).lotId();
        PostedMovement wrongB = stock.post(posting(receipt(twice, "B", FAR, "10", "200"))).get(0);
        PostedMovement wrongC = stock.post(posting(receipt(twice, "C", FAR, "10", "200"))).get(0);
        stock.post(posting(take(MovementType.DISPENSE, good, "-95")));
        undo("2", wrongB.ledgerId(), wrongC.ledgerId());
        assertThat(average(twice, "PH")).isEqualByComparingTo("2");

        long reissued = item();
        long only2 = stock.post(posting(receipt(reissued, "L1", FAR, "10", "2"))).get(0).lotId();
        PostedMovement wrongIssue = stock.post(posting(take(MovementType.DISPENSE, only2, "-5"))).get(0);
        stock.post(posting(receipt(reissued, "L1", FAR, "5", "4")));
        undo("2", wrongIssue.ledgerId());                    // as if never issued: 10 at 2 and 5 at 4
        assertThat(average(reissued, "PH")).isEqualByComparingTo("2.6667");

        long only = item();
        PostedMovement sole = stock.post(posting(receipt(only, "L1", FAR, "10", "200"))).get(0);
        undo("2", sole.ledgerId());
        assertThat(average(only, "PH")).isNull();
    }

    @Test
    void theRecalculationCountsOnlyStockThatIsThere() {
        long item = item();
        PostedMovement wrong = stock.post(posting(receipt(item, "L1", FAR, "10", "200"))).get(0);
        stock.post(posting(take(MovementType.DISPENSE, wrong.lotId(), "-10")));
        stock.post(posting(receipt(item, "L1", FAR, "10", "2")));
        undo("2", wrong.ledgerId());
        stock.post(posting(receipt(item, "L1", FAR, "10", "4")));
        PostedMovement issued = stock.post(posting(take(MovementType.DISPENSE, wrong.lotId(), "-1"))).get(0);
        undo("3", issued.ledgerId());
        assertThat(average(item, "PH")).isEqualByComparingTo("4");
    }

    @Test
    void theRecalculationRoundsAsPostingDid() {
        long item = item();
        long lot = stock.post(posting(receipt(item, "L1", FAR, "1000", "2"))).get(0).lotId();
        stock.post(posting(StockLine.intoLot(MovementType.RECEIPT, lot(item, "L1", FAR), BigDecimal.ONE, "KG",
            new BigDecimal("2000.05"))));
        BigDecimal posted = average(item, "PH");
        PostedMovement issued = stock.post(posting(take(MovementType.DISPENSE, lot, "-1"))).get(0);
        undo("2", issued.ledgerId());
        assertThat(average(item, "PH")).isEqualByComparingTo(posted);
    }

    @Test
    void aReversalThatWouldNotFitTheColumnIsRefused() {
        long item = item();
        long lot = stocked(item, "L1", FAR, "999999999");
        PostedMovement taken = stock.post(posting(take(MovementType.DISPENSE, lot, "-10"))).get(0);
        stocked(item, "L1", FAR, "10");
        invalid("ledgerId", () -> undo("2", taken.ledgerId()));
    }

    @Test
    void aReversalNeverTakesStockBelowZero() {
        long item = item();
        PostedMovement in = stock.post(posting(receipt(item, "L1", FAR, "10"))).get(0);
        stock.post(posting(take(MovementType.DISPENSE, in.lotId(), "-1")));
        refused(Reason.INSUFFICIENT, () -> undo("2", in.ledgerId()));
        assertThat(onHand(in.lotId())).isEqualByComparingTo("9");
    }

    // --- correcting a wrongly dated lot (AHMS-268)

    private static final LocalDate RIGHT = FAR.minusYears(1);

    private int retiredAudits(long lotId) {
        return jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'STOCK_LOT_RETIRED' "
            + "AND entity = 'lot' AND entity_id = ?", Integer.class, String.valueOf(lotId));
    }

    @Test
    void aWronglyDatedReceiptIsReversedRetiredAndReceivedAgainWithTheRightExpiry() {
        long item = item();
        StockPosting wrong = posting(receipt(item, "L1", FAR, "10", "2"));
        PostedMovement received = stock.post(wrong).get(0);
        PostedMovement reversal = undo("2", received.ledgerId()).get(0);
        refused(Reason.LOT_MISMATCH, () -> stocked(item, "L1", RIGHT, "10"));

        stock.retireLot(received.lotId(), "Wrong expiry entered", "tester");
        long corrected = stocked(item, "L1", RIGHT, "10");

        assertThat(corrected).isNotEqualTo(received.lotId());
        assertThat(onHand(corrected)).isEqualByComparingTo("10");
        assertThat(onHand(received.lotId())).isEqualByComparingTo("0");
        assertThat(stock.pick(item, "PH", new BigDecimal("20"), "G").lots())
            .extracting(PickedLot::lotId, PickedLot::expiryDate)
            .containsExactly(tuple(corrected, RIGHT));
        assertThat(ledgerRows(item)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT retire_reason FROM pharmacy.lot WHERE id = ?", String.class,
            received.lotId())).isEqualTo("Wrong expiry entered");
        assertThat(retiredAudits(received.lotId())).isEqualTo(1);

        // Retries of what was done to the old lot still answer as they did, and move nothing.
        assertThat(stock.post(wrong)).containsExactly(received);
        assertThat(undo("2", received.ledgerId())).containsExactly(reversal);
        refused(Reason.KEY_REUSED, () -> stock.post(posting(wrong.idempotencyKey(),
            receipt(item, "L1", RIGHT, "10", "2"))));
        assertThat(onHand(corrected)).isEqualByComparingTo("10");
    }

    @Test
    void aRetriedReceiptIsRecognisedWhenTheNewLotHasTheSameExpiry() {
        long item = item();
        StockPosting first = posting(receipt(item, "L1", FAR, "10"));
        PostedMovement received = stock.post(first).get(0);
        undo("2", received.ledgerId());
        stock.retireLot(received.lotId(), "Wrong lot", "tester");
        stocked(item, "L1", FAR, "7");

        assertThat(stock.post(first)).containsExactly(received);
    }

    @Test
    void theCorrectedReceiptAveragesWithTheOtherStandingOnes() {
        long item = item();
        PostedMovement wrong = stock.post(posting(receipt(item, "L1", FAR, "10", "9"))).get(0);
        stock.post(posting(receipt(item, "L2", FAR, "10", "4")));
        undo("2", wrong.ledgerId());
        stock.retireLot(wrong.lotId(), "Wrong expiry", "tester");
        stock.post(posting(receipt(item, "L1", RIGHT, "10", "2")));

        assertThat(average(item, "PH")).isEqualByComparingTo("3");
    }

    @Test
    void aRetiredLotTakesNoMovement() {
        long lot = stocked(item(), "L1", FAR, "10");
        undo("2", jdbc.queryForObject("SELECT id FROM pharmacy.stock_ledger WHERE lot_id = ?", Long.class, lot));
        stock.retireLot(lot, "Wrong expiry", "tester");

        for (MovementType type : List.of(MovementType.WRITE_OFF, MovementType.DISPENSE)) {
            refused(Reason.NOT_AVAILABLE, () -> stock.post(posting(take(type, lot, "-1"))));
        }
        refused(Reason.NOT_AVAILABLE, () -> stock.post(posting(take(MovementType.PATIENT_RETURN, lot, "1"))));
    }

    @Test
    void retiringAgainChangesNothing() {
        long lot = stocked(item(), "L1", FAR, "10");
        undo("2", jdbc.queryForObject("SELECT id FROM pharmacy.stock_ledger WHERE lot_id = ?", Long.class, lot));
        stock.retireLot(lot, "First reason", "tester");
        stock.retireLot(lot, "Second reason", "other");

        assertThat(jdbc.queryForObject("SELECT retire_reason || ' by ' || retired_by FROM pharmacy.lot WHERE id = ?",
            String.class, lot)).isEqualTo("First reason by tester");
        assertThat(retiredAudits(lot)).isEqualTo(1);
    }

    @Test
    void aLotWithStandingMovementsOrAHoldIsNotRetired() {
        long item = item();
        long stocked = stocked(item, "L1", FAR, "10");
        refused(Reason.LOT_IN_USE, () -> stock.retireLot(stocked, "x", "tester"));
        stock.post(posting(take(MovementType.DISPENSE, stocked, "-10")));
        refused(Reason.LOT_IN_USE, () -> stock.retireLot(stocked, "x", "tester"));
        long blocked = stocked(item, "L2", FAR, "10");
        setState(blocked, LotState.BLOCKED);
        refused(Reason.NOT_AVAILABLE, () -> stock.retireLot(blocked, "x", "tester"));
        assertThat(retiredAudits(stocked)).isZero();
    }

    @Test
    void retiringNeedsAKnownLotAReasonAndAUser() {
        long lot = stocked(item(), "L1", FAR, "10");
        invalid("lotId", () -> stock.retireLot(Long.MAX_VALUE, "x", "tester"));
        invalid("reason", () -> stock.retireLot(lot, " ", "tester"));
        invalid("reason", () -> stock.retireLot(lot, "x".repeat(501), "tester"));
        invalid("userId", () -> stock.retireLot(lot, "x", " "));
    }

    @Test
    void aCallersRollbackUndoesTheRetirementAndItsAudit() {
        long lot = stocked(item(), "L1", FAR, "10");
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            undo("2", jdbc.queryForObject("SELECT id FROM pharmacy.stock_ledger WHERE lot_id = ?", Long.class, lot));
            stock.retireLot(lot, "Wrong expiry", "tester");
        });
        assertThat(jdbc.queryForObject("SELECT retired_at IS NULL FROM pharmacy.lot WHERE id = ?", Boolean.class,
            lot)).isTrue();
        assertThat(retiredAudits(lot)).isZero();
        assertThat(onHand(lot)).isEqualByComparingTo("10");
    }

    @Test
    void correctingAPartlyDispensedLotEndsWithWhatIsOnTheShelf() {
        clock.set(NOW);
        long item = item();
        PostedMovement received = stock.post(posting(receipt(item, "L1", FAR, "10"))).get(0);
        PostedMovement dispensed = stock.post(posting(take(MovementType.DISPENSE, received.lotId(), "-4"))).get(0);
        // The receipt cannot be taken back while some of it is out: newest first.
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            refused(Reason.INSUFFICIENT, () -> undo("2", received.ledgerId(), dispensed.ledgerId()));
        });

        // The right expiry has passed by the time the mistake is found, but not when the goods were dispensed.
        clock.set(Instant.parse("2030-03-20T04:30:00Z"));
        LocalDate right = TODAY.plusDays(1);
        undo("2", dispensed.ledgerId(), received.ledgerId());
        stock.retireLot(received.lotId(), "Wrong expiry", "tester");
        long corrected = stocked(item, "L1", right, "10");
        refused(Reason.EXPIRED, () -> stock.post(posting(take(MovementType.DISPENSE, corrected, "-4"))));
        stock.post(new StockPosting(code(), "TEST", "1", "tester", NOW,
            List.of(take(MovementType.DISPENSE, corrected, "-4"))));

        assertThat(onHand(corrected)).isEqualByComparingTo("6");
    }

    @Test
    void outflowsReversedBeforeInflowsAlwaysEmptiesALot() {
        long item = item();
        PostedMovement first = stock.post(posting(receipt(item, "L1", FAR, "10"))).get(0);
        long lot = first.lotId();
        PostedMovement second = stock.post(posting(receipt(item, "L1", FAR, "5"))).get(0);
        PostedMovement out = stock.post(posting(take(MovementType.DISPENSE, lot, "-12"))).get(0);
        PostedMovement third = stock.post(posting(receipt(item, "L1", FAR, "10"))).get(0);
        undo("2", second.ledgerId());
        // Newest first would leave less than nothing here.
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            refused(Reason.INSUFFICIENT, () -> undo("3", third.ledgerId(), out.ledgerId(), first.ledgerId()));
        });

        undo("4", out.ledgerId(), third.ledgerId(), first.ledgerId());
        stock.retireLot(lot, "Wrong expiry", "tester");
        assertThat(onHand(lot)).isEqualByComparingTo("0");
    }
}
