package com.zettab.ahms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Constraints and triggers the medicine catalogue adds (AHMS-80), with synthetic data only. */
class CatalogueSchemaIT extends PostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private void rolledBack(Runnable body) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    private void refused(String expected, Runnable body) {
        assertThatThrownBy(() -> rolledBack(body)).hasMessageContaining(expected);
    }

    private static String code() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private long item(String name, String form) {
        Long id = jdbc.queryForObject("INSERT INTO pharmacy.item (code, name_en, form_code, rx_only, contains_metal, "
            + "visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
            + "VALUES (?, ?, ?, false, false, false, false, 'G', 'G', 'G') RETURNING id", Long.class, code(), name, form);
        jdbc.update("INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) VALUES (?, 'G', 1)", id);
        return id;
    }

    private void prices(long item, String cost, String sale) {
        jdbc.update("UPDATE pharmacy.item SET cost_price = ?::numeric, sale_price = ?::numeric WHERE id = ?", cost, sale, item);
    }

    @Test
    void costMustBeAboveZeroAndThePriceNotBelowIt() {
        rolledBack(() -> prices(item("Test priced", "F1"), "10", "10"));
        refused("item_cost_price_positive", () -> prices(item("Test priced", "F1"), "0", "10"));
        refused("item_sale_price_not_below_cost", () -> prices(item("Test priced", "F1"), "10", "9.99"));
        refused("item_cost_price_positive", () -> prices(item("Test priced", "F1"), "NaN", "NaN"));
    }

    @Test
    void medicineNamesAreUniqueIgnoringCaseButRawMaterialsAreOutsideTheRule() {
        refused("item_medicine_name_key", () -> {
            item("Test Name", "F1");
            item("test name", "F2");
        });
        rolledBack(() -> {
            item("Test Name", null);
            item("Test Name", null);
        });
    }

    @Test
    void reorderLevelCannotBeNegative() {
        refused("item_reorder_level_not_negative", () -> jdbc.update(
            "INSERT INTO pharmacy.item_reorder_level (item_id, location_code, reorder_level) VALUES (?, 'PH', -1)",
            item("Test reorder", "F1")));
    }

    @Test
    void theFormCanChangeOnlyBeforeFirstUse() {
        rolledBack(() -> {
            long id = item("Test form", "F1");
            jdbc.update("UPDATE pharmacy.item SET form_code = 'F2' WHERE id = ?", id);
        });
        refused("cannot change after first use", () -> {
            long id = item("Test form", "F1");
            jdbc.update("INSERT INTO pharmacy.lot (item_id, location_code, lot_no, expiry_date, state, source_type, "
                + "source_id) VALUES (?, 'PH', 'L1', DATE '2030-01-31', 'AVAILABLE', 'TEST', '1')", id);
            jdbc.update("UPDATE pharmacy.item SET form_code = 'F2' WHERE id = ?", id);
        });
        refused("cannot change after first use", () -> {
            long id = item("Test form", "F1");
            Long transfer = jdbc.queryForObject("INSERT INTO pharmacy.transfer (transfer_no, from_location_code, "
                + "to_location_code, requested_by) VALUES (?, 'S1', 'PH', 'tester') RETURNING id", Long.class, code());
            jdbc.update("INSERT INTO pharmacy.transfer_line (transfer_id, item_id, qty_requested) VALUES (?, ?, 1)",
                transfer, id);
            jdbc.update("UPDATE pharmacy.item SET form_code = 'F2' WHERE id = ?", id);
        });
    }

    @Test
    void thePharmacistAloneHoldsTheCatalogueKey() {
        assertThat(jdbc.queryForList("SELECT r.code FROM core.role_permission rp JOIN core.role r ON r.id = rp.role_id "
            + "JOIN core.permission p ON p.id = rp.permission_id WHERE p.key = 'catalogue.manage' AND r.code IN "
            + "('PHARMACIST', 'ADMIN', 'CASHIER', 'DOCTOR')", String.class)).containsExactly("PHARMACIST");
    }
}
