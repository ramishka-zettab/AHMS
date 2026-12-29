package com.zettab.ahms.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeLevel;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** A file with more rows than the limit is refused, never cut, and nothing is logged (AHMS-146). */
@TestPropertySource(properties = "ahms.reports.max-rows=1")
class ReportLimitIT extends PostgresIntegrationTest {

    private static final LocalDate DAY = LocalDate.of(2042, 1, 5);

    @Autowired
    private ReportService reports;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void tooManyRowsIsAnError() {
        long item = jdbc.queryForObject("WITH i AS (INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, "
            + "visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
            + "VALUES (?, 'Limit item', false, false, false, false, 'G', 'G', 'G') RETURNING id), "
            + "c AS (INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) "
            + "SELECT i.id, 'G', 1 FROM i) SELECT id FROM i", Long.class, "LIMIT" + System.nanoTime());
        long lot = jdbc.queryForObject("INSERT INTO pharmacy.lot (item_id, location_code, lot_no, expiry_date, state, "
            + "source_type, source_id) VALUES (?, 'S1', 'L1', DATE '2099-01-01', 'AVAILABLE', 'TEST', '1') "
            + "RETURNING id", Long.class, item);
        for (int i = 0; i < 2; i++) {
            jdbc.update("INSERT INTO pharmacy.stock_ledger (posting_key, line_no, lot_id, movement_type, qty, ref_type, ref_id, user_id, "
                + "event_at) VALUES (gen_random_uuid()::text, 1, ?, 'RECEIPT', 1, 'TEST', '1', 'tester', TIMESTAMPTZ '2042-01-05 10:00+05:30')", lot);
        }
        AhmsPrincipal keeper = new AhmsPrincipal("424242", Map.of("report.view", false, "store1.view", false),
            Map.of("S1", ScopeLevel.FULL), Set.of());

        assertThatThrownBy(() -> reports.export("store-stock-movements", keeper, "CSV", "en", "CUSTOM", DAY, DAY, null))
            .isInstanceOfSatisfying(InvalidInputException.class,
                e -> assertThat(e.issues()).extracting(i -> i.messageKey()).containsExactly("validation.TooManyRows"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.print_log WHERE user_id = '424242'", Integer.class))
            .isZero();
    }
}
