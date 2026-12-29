package com.zettab.ahms.pharmacy;

import static com.zettab.ahms.pharmacy.StockTestData.FAR;
import static com.zettab.ahms.pharmacy.StockTestData.code;
import static com.zettab.ahms.pharmacy.StockTestData.posting;
import static com.zettab.ahms.pharmacy.StockTestData.receipt;
import static com.zettab.ahms.pharmacy.StockTestData.take;
import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Postings that run at the same time (AHMS-75). Each thread uses its own connection and transaction. */
class StockConcurrencyIT extends PostgresIntegrationTest {

    @Autowired
    private StockService stock;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    /** Starts the actions together and returns each one's result, or the exception it threw. */
    private static List<Object> together(List<Supplier<Object>> actions) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(actions.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (Supplier<Object> action : actions) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return action.get();
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private long stocked(long item, String lotNo, String grams) {
        return stock.post(posting(receipt(item, lotNo, FAR, grams))).get(0).lotId();
    }

    private BigDecimal onHand(long lotId) {
        return jdbc.queryForObject("SELECT on_hand FROM pharmacy.stock_balance WHERE lot_id = ?", BigDecimal.class,
            lotId);
    }

    @RepeatedTest(50)
    void twoTakesOfTheLastUnitLetExactlyOneThrough() throws Exception {
        long lot = stocked(StockTestData.item(jdbc), "L1", "1");
        List<Object> results = together(List.of(
            () -> stock.post(posting(take(MovementType.DISPENSE, lot, "-1"))),
            () -> stock.post(posting(take(MovementType.SALE, lot, "-1")))));

        assertThat(results).filteredOn(r -> r instanceof List<?>).hasSize(1);
        assertThat(results).filteredOn(r -> r instanceof StockRefusedException e
            && e.reason() == StockRefusedException.Reason.INSUFFICIENT).hasSize(1);
        assertThat(onHand(lot)).isEqualByComparingTo("0");
    }

    @RepeatedTest(20)
    void postingsOverTheSameItemsInOppositeOrderDoNotDeadlock() throws Exception {
        long first = stocked(StockTestData.item(jdbc), "L1", "10");
        long second = stocked(StockTestData.item(jdbc), "L1", "10");
        List<Object> results = together(List.of(
            () -> stock.post(posting(take(MovementType.DISPENSE, first, "-1"), take(MovementType.DISPENSE, second, "-1"))),
            () -> stock.post(posting(take(MovementType.DISPENSE, second, "-1"), take(MovementType.DISPENSE, first, "-1")))));

        assertThat(results).allMatch(r -> r instanceof List<?>);
        assertThat(onHand(first)).isEqualByComparingTo("8");
    }

    @RepeatedTest(20)
    void reversingADocumentWhileTheSameItemsMoveDoesNotDeadlock() throws Exception {
        long first = stocked(StockTestData.item(jdbc), "L1", "10");
        long second = stocked(StockTestData.item(jdbc), "L1", "10");
        List<PostedMovement> taken = stock.post(posting(take(MovementType.DISPENSE, first, "-1"),
            take(MovementType.DISPENSE, second, "-1")));
        List<Long> backwards = List.of(taken.get(1).ledgerId(), taken.get(0).ledgerId());

        List<Object> results = together(List.of(
            () -> stock.reverse(backwards, "TEST", "2", "tester"),
            () -> stock.post(posting(take(MovementType.DISPENSE, first, "-1"), take(MovementType.DISPENSE, second, "-1")))));

        assertThat(results).allMatch(r -> r instanceof List<?>);
        assertThat(onHand(first)).isEqualByComparingTo("9");
    }

    @RepeatedTest(10)
    void theSameKeyAtOnceMovesStockOnce() throws Exception {
        long item = StockTestData.item(jdbc);
        StockPosting posting = posting(code(), receipt(item, "L1", FAR, "5"));
        List<Object> results = together(List.of(() -> stock.post(posting), () -> stock.post(posting)));

        assertThat(results.get(0)).isInstanceOf(List.class).isEqualTo(results.get(1));
        assertThat(jdbc.queryForObject("SELECT sum(b.on_hand) FROM pharmacy.stock_balance b JOIN pharmacy.lot l "
            + "ON l.id = b.lot_id WHERE l.item_id = ?", BigDecimal.class, item)).isEqualByComparingTo("5");
    }

    @RepeatedTest(10)
    void receiptsAtOnceAllCountTowardsTheAverage() throws Exception {
        long item = StockTestData.item(jdbc);
        List<Object> results = together(List.of(
            () -> stock.post(posting(receipt(item, "L1", FAR, "10", "2"))),
            () -> stock.post(posting(receipt(item, "L2", FAR, "30", "4")))));

        assertThat(results).allMatch(r -> r instanceof List<?>);
        assertThat(jdbc.queryForObject("SELECT average_cost FROM pharmacy.stock_cost WHERE item_id = ?",
            BigDecimal.class, item)).isEqualByComparingTo("3.5");
    }

    @Test
    void aTakeWaitsForALotBeingBlockedAndThenRefuses() throws Exception {
        long lot = stocked(StockTestData.item(jdbc), "L1", "5");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Object> take = transactions.execute(status -> {
                jdbc.update("UPDATE pharmacy.lot SET state = 'BLOCKED' WHERE id = ?", lot);
                Future<Object> future = pool.submit(() -> {
                    try {
                        return stock.post(posting(take(MovementType.DISPENSE, lot, "-1")));
                    } catch (StockRefusedException e) {
                        return e.reason();
                    }
                });
                jdbc.execute("SELECT pg_sleep(0.5)");
                assertThat(future.isDone()).isFalse();
                return future;
            });
            assertThat(take.get(30, TimeUnit.SECONDS)).isEqualTo(StockRefusedException.Reason.NOT_AVAILABLE);
        } finally {
            pool.shutdownNow();
        }
    }

    // --- retiring a lot (AHMS-268)

    /** A lot whose only receipt has been reversed, so it may be retired. Returns the lot id. */
    private long emptied(long item) {
        PostedMovement received = stock.post(posting(receipt(item, "L1", FAR, "5"))).get(0);
        stock.reverse(List.of(received.ledgerId()), "TEST", "2", "tester");
        return received.lotId();
    }

    /** Runs {@code first} in a transaction, starts {@code second}, and checks it waits until the commit. */
    private Object afterwards(Runnable first, Supplier<Object> second) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Object> waiting = transactions.execute(status -> {
                first.run();
                Future<Object> future = pool.submit(() -> {
                    try {
                        return second.get();
                    } catch (RuntimeException e) {
                        return e;
                    }
                });
                jdbc.execute("SELECT pg_sleep(0.5)");
                assertThat(future.isDone()).isFalse();
                return future;
            });
            return waiting.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    private long insertReceipt(long lot) {
        return jdbc.queryForObject("INSERT INTO pharmacy.stock_ledger (lot_id, movement_type, qty, ref_type, ref_id, "
            + "user_id, event_at, posting_key, line_no) VALUES (?, 'RECEIPT', 1, 'TEST', '1', 'tester', now(), ?, 1) "
            + "RETURNING id", Long.class, lot, code());
    }

    @Test
    void aReceiptWaitsForARetirementAndStartsANewLot() throws Exception {
        long item = StockTestData.item(jdbc);
        long lot = emptied(item);
        Object result = afterwards(() -> stock.retireLot(lot, "Wrong expiry", "tester"),
            () -> stocked(item, "L1", "3"));

        assertThat(result).isInstanceOf(Long.class).isNotEqualTo(lot);
    }

    @Test
    void aMovementWrittenDuringARetirementIsRefused() throws Exception {
        long lot = emptied(StockTestData.item(jdbc));
        Object result = afterwards(() -> stock.retireLot(lot, "Wrong expiry", "tester"), () -> insertReceipt(lot));

        assertThat(result).asString().contains("is retired");
        assertThat(onHand(lot)).isEqualByComparingTo("0");
    }

    @Test
    void aRetirementWaitsForAMovementBeingWritten() throws Exception {
        long lot = emptied(StockTestData.item(jdbc));
        Object result = afterwards(() -> insertReceipt(lot), () -> jdbc.update("UPDATE pharmacy.lot SET "
            + "retired_at = now(), retired_by = 'tester', retire_reason = 'x' WHERE id = ?", lot));

        assertThat(result).asString().contains("not reversed");
    }

    @RepeatedTest(20)
    void reversingAndRetiringAtOnceDoNotDeadlock() throws Exception {
        PostedMovement received = stock.post(posting(receipt(StockTestData.item(jdbc), "L1", FAR, "5"))).get(0);
        List<Object> results = together(List.of(
            () -> stock.reverse(List.of(received.ledgerId()), "TEST", "2", "tester"),
            () -> {
                stock.retireLot(received.lotId(), "Wrong expiry", "tester");
                return "retired";
            }));

        assertThat(results.get(0)).isInstanceOf(List.class);
        assertThat(results.get(1)).satisfiesAnyOf(
            r -> assertThat(r).isEqualTo("retired"),
            r -> assertThat(r).isInstanceOfSatisfying(StockRefusedException.class,
                e -> assertThat(e.reason()).isEqualTo(StockRefusedException.Reason.LOT_IN_USE)));
    }

    @RepeatedTest(10)
    void twoRetirementsAtOnceWriteOneAuditRecord() throws Exception {
        long lot = emptied(StockTestData.item(jdbc));
        Supplier<Object> retire = () -> {
            stock.retireLot(lot, "Wrong expiry", "tester");
            return "retired";
        };
        assertThat(together(List.of(retire, retire))).containsOnly("retired");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE action = 'STOCK_LOT_RETIRED' "
            + "AND entity_id = ?", Integer.class, String.valueOf(lot))).isEqualTo(1);
    }
}
