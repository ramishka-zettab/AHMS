package com.zettab.ahms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Constraints and triggers of the stock engine tables (AHMS-72), with synthetic data only. */
class StockSchemaIT extends PostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private Flyway flyway;

    /** Runs in a transaction that is always rolled back, so no test leaves rows behind. */
    private void rolledBack(Runnable body) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    /** A statement that must fail, in its own transaction because a failure aborts it. */
    private void refused(String expected, Runnable body) {
        assertThatThrownBy(() -> rolledBack(body)).hasMessageContaining(expected);
    }

    private static String code() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private long item(String code) {
        Long id = jdbc.queryForObject("INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, visha, "
            + "external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
            + "VALUES (?, 'Test item', false, false, false, false, 'KG', 'G', 'G') RETURNING id", Long.class, code);
        conversion(id, "G", "1");
        conversion(id, "KG", "1000");
        return id;
    }

    private void conversion(long item, String unit, String factor) {
        jdbc.update("INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) VALUES (?, ?, ?::numeric)",
            item, unit, factor);
    }

    private long lot(long item, String location, String lotNo) {
        return jdbc.queryForObject("INSERT INTO pharmacy.lot (item_id, location_code, lot_no, expiry_date, state, "
            + "source_type, source_id) VALUES (?, ?, ?, DATE '2030-01-31', 'AVAILABLE', 'TEST', '1') RETURNING id",
            Long.class, item, location, lotNo);
    }

    private long stockedLot(String qty) {
        long lot = lot(item(code()), "PH", "L1");
        move(lot, "RECEIPT", qty);
        return lot;
    }

    private long move(long lot, String type, String qty) {
        return jdbc.queryForObject("INSERT INTO pharmacy.stock_ledger (lot_id, movement_type, qty, ref_type, ref_id, "
            + "user_id, event_at, posting_key, line_no) VALUES (?, ?, ?::numeric, 'TEST', '1', 'tester', now(), "
            + "gen_random_uuid()::text, 1) RETURNING id",
            Long.class, lot, type, qty);
    }

    private void reverse(long original, long lot, String type, String qty) {
        jdbc.update("INSERT INTO pharmacy.stock_ledger (lot_id, movement_type, qty, ref_type, ref_id, reverses_id, "
            + "user_id, event_at, posting_key, line_no) VALUES (?, ?, ?, 'TEST', '1', ?, 'tester', now(), "
            + "gen_random_uuid()::text, 1)",
            lot, type, new BigDecimal(qty), original);
    }

    private BigDecimal onHand(long lot) {
        return jdbc.queryForObject("SELECT on_hand FROM pharmacy.stock_balance WHERE lot_id = ?", BigDecimal.class, lot);
    }

    // --- seed

    @Test
    void theThreeLocationsAndEveryStockUnitAreSeeded() {
        assertThat(jdbc.queryForList("SELECT code FROM pharmacy.stock_location", String.class))
            .contains("PH", "S1", "S2");
        List<String> missing = jdbc.queryForList("SELECT i.code FROM core.ref_item i JOIN core.ref_list l "
            + "ON l.id = i.list_id WHERE l.list_key = 'stock_unit' AND NOT EXISTS "
            + "(SELECT 1 FROM pharmacy.unit u WHERE u.code = i.code)", String.class);
        assertThat(missing).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM core.ref_list WHERE list_key = 'medicine_form'",
            Integer.class)).isEqualTo(1);
    }

    // --- locations, items and units

    @Test
    void locationAndUnitCodesAreChecked() {
        refused("stock_location_code_format",
            () -> jdbc.update("INSERT INTO pharmacy.stock_location (code, label_en) VALUES ('bad code', 'x')"));
        refused("stock_location_code_key",
            () -> jdbc.update("INSERT INTO pharmacy.stock_location (code, label_en) VALUES ('PH', 'x')"));
        refused("stock_location_label_en_not_blank",
            () -> jdbc.update("INSERT INTO pharmacy.stock_location (code, label_en) VALUES (?, ' ')", code()));
        refused("unit_code_format", () -> jdbc.update("INSERT INTO pharmacy.unit (code) VALUES ('bad code')"));
    }

    @Test
    void anItemNeedsACodeANameAndEverySafetyFlag() {
        refused("item_code_key", () -> {
            String code = code();
            item(code);
            item(code);
        });
        refused("item_code_not_blank", () -> item(" "));
        refused("item_name_en_not_blank", () -> {
            item(code());
            jdbc.update("UPDATE pharmacy.item SET name_en = ' '");
        });
        refused("visha", () -> jdbc.update("INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, "
            + "external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
            + "VALUES (?, 'x', false, false, false, 'G', 'G', 'G')", code()));
    }

    @Test
    void conversionsArePositiveAndTheBaseUnitHasFactorOne() {
        refused("item_unit_conversion_factor_positive", () -> conversion(item(code()), "ML", "0"));
        refused("item_unit_conversion_factor_positive", () -> conversion(item(code()), "ML", "-2"));
        refused("item_unit_conversion_unit_code_fkey", () -> conversion(item(code()), "NO_SUCH_UNIT", "1"));
        refused("base unit", () -> jdbc.update("UPDATE pharmacy.item_unit_conversion SET factor_to_base = 2 "
            + "WHERE item_id = ? AND unit_code = 'G'", item(code())));
    }

    @Test
    void everyDefaultUnitNeedsAConversion() {
        for (String column : List.of("bought_unit", "base_unit", "dispensed_unit")) {
            refused("item_" + column + "_fk", () -> {
                String[] units = {"G", "G", "G"};
                units[List.of("bought_unit", "base_unit", "dispensed_unit").indexOf(column)] = "ML";
                Long id = jdbc.queryForObject("INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, "
                    + "visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
                    + "VALUES (?, 'x', false, false, false, false, ?, ?, ?) RETURNING id",
                    Long.class, code(), units[0], units[1], units[2]);
                conversion(id, "G", "1");
                jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");
            });
        }
    }

    @Test
    void theCodeAndBaseUnitOfAnItemNeverChange() {
        refused("cannot change", () -> jdbc.update("UPDATE pharmacy.item SET code = ? WHERE id = ?",
            code(), item(code())));
        refused("cannot change", () -> jdbc.update("UPDATE pharmacy.item SET base_unit_code = 'KG' WHERE id = ?",
            item(code())));
    }

    // --- lots

    @Test
    void aLotIsChecked() {
        refused("lot_state", () -> jdbc.update("UPDATE pharmacy.lot SET state = 'EXPIRED' WHERE id = ?",
            lot(item(code()), "PH", "L1")));
        refused("lot_unit_cost_not_negative", () -> jdbc.update("UPDATE pharmacy.lot SET unit_cost = -1 "
            + "WHERE id = ?", lot(item(code()), "PH", "L1")));
        refused("lot_lot_no_not_blank", () -> lot(item(code()), "PH", " "));
        refused("expiry_date", () -> jdbc.update("INSERT INTO pharmacy.lot (item_id, location_code, lot_no, state, "
            + "source_type, source_id) VALUES (?, 'PH', 'L1', 'AVAILABLE', 'TEST', '1')", item(code())));
        refused("lot_number_key", () -> {
            long item = item(code());
            lot(item, "PH", "abc");
            lot(item, "PH", "ABC");
        });
        rolledBack(() -> {
            long item = item(code());
            lot(item, "PH", "L1");
            lot(item, "S1", "L1");
        });
    }

    @Test
    void theIdentityAndExpiryOfALotNeverChangeButItsStateMay() {
        refused("cannot change", () -> jdbc.update("UPDATE pharmacy.lot SET expiry_date = DATE '2031-01-01' "
            + "WHERE id = ?", lot(item(code()), "PH", "L1")));
        refused("cannot change", () -> jdbc.update("UPDATE pharmacy.lot SET location_code = 'S1' WHERE id = ?",
            lot(item(code()), "PH", "L1")));
        rolledBack(() -> assertThat(jdbc.update("UPDATE pharmacy.lot SET state = 'BLOCKED' WHERE id = ?",
            lot(item(code()), "PH", "L1"))).isEqualTo(1));
    }

    // --- balance and ledger

    @Test
    void theBalanceFollowsTheLedger() {
        rolledBack(() -> {
            long lot = lot(item(code()), "PH", "L1");
            assertThat(onHand(lot)).isEqualByComparingTo("0");
            move(lot, "RECEIPT", "10");
            move(lot, "DISPENSE", "-4");
            assertThat(onHand(lot)).isEqualByComparingTo("6");
        });
    }

    @Test
    void stockNeverGoesBelowZeroAndTheRefusedMovementIsNotKept() {
        refused("stock_balance_on_hand_not_negative", () -> move(stockedLot("3"), "DISPENSE", "-4"));
        rolledBack(() -> {
            long lot = stockedLot("3");
            jdbc.execute("SAVEPOINT refused_take");
            assertThatThrownBy(() -> move(lot, "DISPENSE", "-4"))
                .hasMessageContaining("stock_balance_on_hand_not_negative");
            jdbc.execute("ROLLBACK TO SAVEPOINT refused_take");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM pharmacy.stock_ledger WHERE lot_id = ?",
                Integer.class, lot)).isEqualTo(1);
        });
    }

    @Test
    void theBalanceCannotBeWrittenDirectly() {
        refused("only through the ledger", () -> jdbc.update("UPDATE pharmacy.stock_balance SET on_hand = 99 "
            + "WHERE lot_id = ?", stockedLot("1")));
        refused("only through the ledger", () -> jdbc.update("DELETE FROM pharmacy.stock_balance WHERE lot_id = ?",
            stockedLot("1")));
        refused("only through the ledger", () -> jdbc.update("INSERT INTO pharmacy.stock_balance (lot_id, on_hand) "
            + "VALUES (?, 5)", stockedLot("1")));
        refused("only through the ledger", () -> jdbc.execute("TRUNCATE pharmacy.stock_balance"));
    }

    @Test
    void aMovementHasAKnownTypeAndTheRightSign() {
        refused("stock_ledger_movement_type", () -> move(stockedLot("5"), "GIFT", "1"));
        refused("stock_ledger_qty_not_zero", () -> move(stockedLot("5"), "COUNT_ADJUSTMENT", "0"));
        refused("stock_ledger_qty_sign", () -> move(stockedLot("5"), "RECEIPT", "-1"));
        refused("stock_ledger_qty_sign", () -> move(stockedLot("5"), "DISPENSE", "1"));
    }

    @Test
    void theLedgerIsAppendOnly() {
        refused("append-only", () -> jdbc.update("UPDATE pharmacy.stock_ledger SET user_id = 'x' WHERE lot_id = ?",
            stockedLot("1")));
        refused("append-only", () -> jdbc.update("DELETE FROM pharmacy.stock_ledger WHERE lot_id = ?",
            stockedLot("1")));
        refused("append-only", () -> jdbc.execute("TRUNCATE pharmacy.stock_ledger"));
    }

    @Test
    void aReversalUndoesOneMovementOnce() {
        rolledBack(() -> {
            long lot = stockedLot("10");
            long taken = move(lot, "DISPENSE", "-4");
            reverse(taken, lot, "DISPENSE", "4");
            assertThat(onHand(lot)).isEqualByComparingTo("10");
        });
        refused("stock_ledger_reverses_id_key", () -> {
            long lot = stockedLot("10");
            long taken = move(lot, "DISPENSE", "-4");
            reverse(taken, lot, "DISPENSE", "4");
            reverse(taken, lot, "DISPENSE", "4");
        });
        refused("does not match", () -> {
            long lot = stockedLot("10");
            reverse(move(lot, "DISPENSE", "-4"), lot, "DISPENSE", "3");
        });
        refused("does not match", () -> {
            long lot = stockedLot("10");
            reverse(move(lot, "DISPENSE", "-4"), lot, "SALE", "4");
        });
        refused("does not match", () -> {
            long lot = stockedLot("10");
            long other = stockedLot("10");
            reverse(move(lot, "DISPENSE", "-4"), other, "DISPENSE", "4");
        });
        refused("does not match", () -> {
            long lot = stockedLot("10");
            long taken = move(lot, "DISPENSE", "-4");
            reverse(taken, lot, "DISPENSE", "4");
            long reversal = jdbc.queryForObject("SELECT id FROM pharmacy.stock_ledger WHERE reverses_id = ?",
                Long.class, taken);
            reverse(reversal, lot, "DISPENSE", "-4");
        });
    }

    @Test
    void twoTakesOfTheLastUnitAtOnceLetExactlyOneThrough() throws Exception {
        // Committed rows: the ledger cannot be cleaned up, so the codes are random.
        long lot = transactions.execute(status -> stockedLot("1"));
        List<CompletableFuture<Boolean>> takes = List.of(take(lot), take(lot));
        int succeeded = 0;
        for (CompletableFuture<Boolean> take : takes) {
            succeeded += take.get(30, TimeUnit.SECONDS) ? 1 : 0;
        }
        assertThat(succeeded).isEqualTo(1);
        assertThat(onHand(lot)).isEqualByComparingTo("0");
    }

    private CompletableFuture<Boolean> take(long lot) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                transactions.executeWithoutResult(status -> move(lot, "DISPENSE", "-1"));
                return true;
            } catch (org.springframework.dao.DataIntegrityViolationException refused) {
                return false;
            }
        });
    }

    // --- transfers

    private long transfer(String from, String to) {
        return jdbc.queryForObject("INSERT INTO pharmacy.transfer (transfer_no, from_location_code, "
            + "to_location_code, requested_by) VALUES (?, ?, ?, 'tester') RETURNING id", Long.class, code(), from, to);
    }

    private void setTransfer(String assignments) {
        long id = transfer("S1", "PH");
        jdbc.update("UPDATE pharmacy.transfer SET " + assignments + " WHERE id = ?", id);
    }

    @Test
    void aTransferGoesBetweenTwoPlacesAndRecordsWhoDidWhat() {
        refused("transfer_two_locations", () -> transfer("PH", "PH"));
        refused("transfer_status", () -> setTransfer("status = 'LOST'"));
        refused("transfer_rejected_has_reason", () -> setTransfer("status = 'REJECTED'"));
        refused("transfer_issued_has_who", () -> setTransfer("status = 'ISSUED'"));
        refused("transfer_issued_has_who", () -> setTransfer("issued_by = 'x'"));
        refused("transfer_issued_has_who",
            () -> setTransfer("status = 'CANCELLED', issued_by = 'x', issued_at = now()"));
        refused("transfer_received_has_who",
            () -> setTransfer("status = 'RECEIVED', issued_by = 'x', issued_at = now()"));
    }

    private long line(long transfer, long item, String qty) {
        return jdbc.queryForObject("INSERT INTO pharmacy.transfer_line (transfer_id, item_id, qty_requested) "
            + "VALUES (?, ?, ?::numeric) RETURNING id", Long.class, transfer, item, qty);
    }

    private void drawn(long line, long lot, long item, String issued, String received, String damaged) {
        jdbc.update("INSERT INTO pharmacy.transfer_line_lot (transfer_line_id, lot_id, item_id, qty_issued, "
            + "qty_received, qty_damaged) VALUES (?, ?, ?, ?::numeric, ?::numeric, ?::numeric)",
            line, lot, item, issued, received, damaged);
    }

    /** One line with one drawn lot of the same item. */
    private void drawnLine(String issued, String received, String damaged) {
        long item = item(code());
        drawn(line(transfer("S1", "PH"), item, "10"), lot(item, "S1", "L1"), item, issued, received, damaged);
    }

    @Test
    void transferLinesAndDrawnLotsAreChecked() {
        refused("transfer_line_qty_positive", () -> line(transfer("S1", "PH"), item(code()), "0"));
        refused("transfer_line_item_key", () -> {
            long transfer = transfer("S1", "PH");
            long item = item(code());
            line(transfer, item, "1");
            line(transfer, item, "1");
        });
        refused("transfer_line_lot_lot_fk", () -> {
            long item = item(code());
            drawn(line(transfer("S1", "PH"), item, "1"), lot(item(code()), "S1", "L1"), item, "1", null, null);
        });
        refused("transfer_line_lot_issued_positive", () -> drawnLine("0", null, null));
        refused("transfer_line_lot_received", () -> drawnLine("5", "6", "0"));
        refused("transfer_line_lot_received", () -> drawnLine("5", "4", "5"));
        refused("transfer_line_lot_received", () -> drawnLine("5", "4", null));
        rolledBack(() -> drawnLine("5", "4", "1"));
    }

    // --- counts

    private long count() {
        return jdbc.queryForObject("INSERT INTO pharmacy.stock_count (location_code, started_by) "
            + "VALUES ('PH', 'tester') RETURNING id", Long.class);
    }

    private void countLine(long count, long lot, String counted) {
        jdbc.update("INSERT INTO pharmacy.stock_count_line (stock_count_id, lot_id, qty_expected, qty_counted) "
            + "VALUES (?, ?, 5, ?::numeric)", count, lot, counted);
    }

    @Test
    void stockCountsAreChecked() {
        refused("stock_count_status",
            () -> jdbc.update("UPDATE pharmacy.stock_count SET status = 'DONE' WHERE id = ?", count()));
        refused("stock_count_approval", () -> jdbc.update("UPDATE pharmacy.stock_count SET approved_by = 'x', "
            + "approved_at = now() WHERE id = ?", count()));
        refused("stock_count_approval",
            () -> jdbc.update("UPDATE pharmacy.stock_count SET approved_by = 'x' WHERE id = ?", count()));
        refused("stock_count_line_lot_key", () -> {
            long count = count();
            long lot = stockedLot("5");
            countLine(count, lot, "5");
            countLine(count, lot, "5");
        });
        refused("stock_count_line_qty_not_negative", () -> countLine(count(), stockedLot("5"), "-1"));
    }

    // --- review findings: not-a-number, blank text, other location, unit registration, balance rights

    @Test
    void notANumberIsRefusedEverywhereAQuantityOrCostGoes() {
        refused("stock_ledger_qty_not_zero", () -> move(stockedLot("5"), "RECEIPT", "NaN"));
        refused("stock_balance_on_hand_not_negative", () -> {
            long lot = stockedLot("5");
            jdbc.execute("ALTER TABLE pharmacy.stock_ledger DROP CONSTRAINT stock_ledger_qty_not_zero");
            move(lot, "RECEIPT", "NaN");
        });
        refused("item_unit_conversion_factor_positive", () -> conversion(item(code()), "ML", "NaN"));
        refused("lot_unit_cost_not_negative", () -> jdbc.update("UPDATE pharmacy.lot SET unit_cost = 'NaN' "
            + "WHERE id = ?", lot(item(code()), "PH", "L1")));
        refused("transfer_line_qty_positive", () -> line(transfer("S1", "PH"), item(code()), "NaN"));
        refused("transfer_line_lot_issued_positive", () -> drawnLine("NaN", null, null));
        refused("stock_count_line_qty_not_negative", () -> countLine(count(), stockedLot("5"), "NaN"));
    }

    @Test
    void referencesUsersAndNumbersCannotBeBlank() {
        for (String column : List.of("ref_type", "ref_id", "user_id")) {
            refused("stock_ledger_" + column + "_not_blank", () -> {
                long lot = stockedLot("5");
                List<String> values = new java.util.ArrayList<>(List.of("TEST", "1", "tester"));
                values.set(List.of("ref_type", "ref_id", "user_id").indexOf(column), " ");
                jdbc.update("INSERT INTO pharmacy.stock_ledger (lot_id, movement_type, qty, ref_type, ref_id, "
                    + "user_id, event_at, posting_key, line_no) VALUES (?, 'RECEIPT', 1, ?, ?, ?, now(), "
                    + "gen_random_uuid()::text, 1)",
                    lot, values.get(0), values.get(1), values.get(2));
            });
        }
        for (String column : List.of("source_type", "source_id")) {
            refused("lot_" + column + "_not_blank", () -> jdbc.update("INSERT INTO pharmacy.lot (item_id, "
                + "location_code, lot_no, expiry_date, state, source_type, source_id) VALUES (?, 'PH', 'L1', "
                + "DATE '2030-01-31', 'AVAILABLE', ?, ?)", item(code()),
                column.equals("source_type") ? " " : "TEST", column.equals("source_id") ? " " : "1"));
        }
        refused("transfer_transfer_no_not_blank", () -> setTransfer("transfer_no = ' '"));
        refused("transfer_requested_by_not_blank", () -> setTransfer("requested_by = ' '"));
        refused("transfer_issued_by_not_blank",
            () -> setTransfer("status = 'ISSUED', issued_by = ' ', issued_at = now()"));
        refused("transfer_received_by_not_blank", () -> setTransfer("status = 'RECEIVED', issued_by = 'x', "
            + "issued_at = now(), received_by = ' ', received_at = now()"));
        refused("stock_count_started_by_not_blank",
            () -> jdbc.update("UPDATE pharmacy.stock_count SET started_by = ' ' WHERE id = ?", count()));
        refused("stock_count_approved_by_not_blank", () -> jdbc.update("UPDATE pharmacy.stock_count SET "
            + "status = 'POSTED', approved_by = ' ', approved_at = now() WHERE id = ?", count()));
    }

    @Test
    void aCountListsOnlyLotsOfItsOwnLocation() {
        refused("another location", () -> countLine(count(), lot(item(code()), "S1", "L1"), "1"));
        refused("cannot change",
            () -> jdbc.update("UPDATE pharmacy.stock_count SET location_code = 'S1' WHERE id = ?", count()));
    }

    @Test
    void costsAreNotNegativeAndAPostingLineIsStoredOnce() {
        for (String cost : List.of("-1", "NaN")) {
            refused("stock_cost_average_not_negative", () -> jdbc.update("INSERT INTO pharmacy.stock_cost "
                + "(item_id, location_code, average_cost) VALUES (?, 'PH', ?::numeric)", item(code()), cost));
            refused("stock_ledger_unit_cost_not_negative", () -> costed(stockedLot("5"), cost, code(), 1));
        }
        refused("stock_ledger_posting_key_not_blank", () -> costed(stockedLot("5"), "1", " ", 1));
        refused("stock_ledger_line_no_positive", () -> costed(stockedLot("5"), "1", code(), 0));
        refused("stock_ledger_posting_key", () -> {
            long lot = stockedLot("5");
            String key = code();
            costed(lot, "1", key, 1);
            costed(lot, "1", key, 1);
        });
    }

    private void costed(long lot, String unitCost, String postingKey, int lineNo) {
        jdbc.update("INSERT INTO pharmacy.stock_ledger (lot_id, movement_type, qty, ref_type, ref_id, user_id, "
            + "event_at, unit_cost, posting_key, line_no) VALUES (?, 'RECEIPT', 1, 'TEST', '1', 'tester', now(), "
            + "?::numeric, ?, ?)", lot, unitCost, postingKey, lineNo);
    }

    @Test
    void aStockUnitAddedLaterIsRegisteredAtTheNextMigrate() {
        String unit = code();
        jdbc.update("INSERT INTO core.ref_item (list_id, code, label_en) SELECT id, ?, 'Test unit' "
            + "FROM core.ref_list WHERE list_key = 'stock_unit'", unit);
        try {
            flyway.migrate();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM pharmacy.unit WHERE code = ?", Integer.class, unit))
                .isEqualTo(1);
        } finally {
            // Reference items are never deleted.
            jdbc.update("UPDATE core.ref_item SET active = false WHERE code = ?", unit);
        }
    }

    @Test
    void aRoleThatMayOnlyWriteTheLedgerStillMovesStockButCannotTouchTheBalance() {
        String role = code().toLowerCase();
        rolledBack(() -> {
            long lot = stockedLot("5");
            actAs(role);
            move(lot, "DISPENSE", "-2");
            jdbc.execute("RESET ROLE");
            assertThat(onHand(lot)).isEqualByComparingTo("3");
        });
        assertThatThrownBy(() -> rolledBack(() -> {
            long lot = stockedLot("5");
            actAs(role);
            jdbc.update("UPDATE pharmacy.stock_balance SET on_hand = 99 WHERE lot_id = ?", lot);
        })).hasStackTraceContaining("permission denied for table stock_balance");
        // Nor may it borrow the owner's rights by hanging the balance writer on a table of its own.
        assertThatThrownBy(() -> rolledBack(() -> {
            actAs(role);
            jdbc.execute("CREATE TEMP TABLE fake (lot_id bigint, qty numeric, reverses_id bigint) ON COMMIT DROP");
            jdbc.execute("CREATE TRIGGER fake_apply AFTER INSERT ON fake FOR EACH ROW "
                + "EXECUTE FUNCTION pharmacy.stock_ledger_apply()");
        })).hasStackTraceContaining("permission denied for function");
    }

    /** A new role with no write right on the balance, until the transaction is rolled back. */
    private void actAs(String role) {
        jdbc.execute("CREATE ROLE " + role);
        jdbc.execute("GRANT USAGE ON SCHEMA pharmacy TO " + role);
        jdbc.execute("GRANT SELECT, INSERT ON pharmacy.stock_ledger TO " + role);
        jdbc.execute("GRANT SELECT ON pharmacy.stock_balance TO " + role);
        jdbc.execute("GRANT UPDATE ON pharmacy.stock_ledger TO " + role);
        jdbc.execute("SET LOCAL ROLE " + role);
    }

    // --- retiring a lot (AHMS-268)

    private int retire(long lot) {
        return jdbc.update("UPDATE pharmacy.lot SET retired_at = now(), retired_by = 'tester', "
            + "retire_reason = 'wrong expiry' WHERE id = ?", lot);
    }

    @Test
    void retiringALotNeedsWhenWhoAndWhy() {
        refused("lot_retired_has_who_and_why", () -> jdbc.update("UPDATE pharmacy.lot SET retired_at = now() "
            + "WHERE id = ?", lot(item(code()), "PH", "L1")));
        refused("lot_retired_by_not_blank", () -> jdbc.update("UPDATE pharmacy.lot SET retired_at = now(), "
            + "retired_by = ' ', retire_reason = 'x' WHERE id = ?", lot(item(code()), "PH", "L1")));
        refused("lot_retire_reason_not_blank", () -> jdbc.update("UPDATE pharmacy.lot SET retired_at = now(), "
            + "retired_by = 'x', retire_reason = ' ' WHERE id = ?", lot(item(code()), "PH", "L1")));
    }

    @Test
    void onlyALotWithEveryMovementReversedAndNoHoldIsRetired() {
        refused("not reversed", () -> retire(stockedLot("5")));
        refused("not reversed", () -> {
            long lot = stockedLot("5");
            move(lot, "DISPENSE", "-5");
            retire(lot);
        });
        for (String state : List.of("BLOCKED", "REJECTED")) {
            refused("cannot be retired", () -> {
                long lot = lot(item(code()), "PH", "L1");
                jdbc.update("UPDATE pharmacy.lot SET state = ? WHERE id = ?", state, lot);
                retire(lot);
            });
        }
        rolledBack(() -> {
            long lot = lot(item(code()), "PH", "L1");
            long received = move(lot, "RECEIPT", "5");
            reverse(received, lot, "RECEIPT", "-5");
            assertThat(retire(lot)).isEqualTo(1);
        });
    }

    @Test
    void aRetiredLotNeverChangesAndTakesNoMovement() {
        for (String change : List.of("retired_at = NULL, retired_by = NULL, retire_reason = NULL",
            "state = 'BLOCKED'", "retire_reason = 'other'")) {
            refused("a retired lot cannot change", () -> {
                long lot = lot(item(code()), "PH", "L1");
                retire(lot);
                jdbc.update("UPDATE pharmacy.lot SET " + change + " WHERE id = ?", lot);
            });
        }
        refused("is retired", () -> {
            long lot = lot(item(code()), "PH", "L1");
            retire(lot);
            move(lot, "RECEIPT", "1");
        });
    }

    @Test
    void aRetiredLotFreesItsNumber() {
        rolledBack(() -> {
            long item = item(code());
            retire(lot(item, "PH", "abc"));
            lot(item, "PH", "ABC");
        });
        refused("lot_number_key", () -> {
            long item = item(code());
            retire(lot(item, "PH", "L1"));
            lot(item, "PH", "L1");
            lot(item, "PH", "l1");
        });
    }
}
