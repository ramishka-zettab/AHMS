package com.zettab.ahms.pharmacy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Synthetic items and postings. Codes are random because ledger rows can never be deleted. */
final class StockTestData {

    static final LocalDate FAR = LocalDate.of(2099, 1, 31);

    private StockTestData() {
    }

    static String code() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    /** A new item kept in grams, also usable in KG (1000 g). */
    static long item(JdbcTemplate jdbc) {
        return jdbc.queryForObject("WITH i AS (INSERT INTO pharmacy.item (code, name_en, rx_only, contains_metal, "
            + "visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code) "
            + "VALUES (?, 'Test item', false, false, false, false, 'KG', 'G', 'G') RETURNING id), "
            + "c AS (INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) "
            + "SELECT i.id, u.code, u.factor FROM i, (VALUES ('G', 1), ('KG', 1000)) AS u(code, factor)) "
            + "SELECT id FROM i", Long.class, code());
    }

    static StockPosting posting(StockLine... lines) {
        return posting(code(), lines);
    }

    static StockPosting posting(String key, StockLine... lines) {
        return new StockPosting(key, "TEST", "1", "tester", null, List.of(lines));
    }

    static NewLot lot(long item, String lotNo, LocalDate expiry) {
        return new NewLot(item, "PH", lotNo, expiry, LotState.AVAILABLE);
    }

    static StockLine receipt(long item, String lotNo, LocalDate expiry, String grams) {
        return receipt(item, lotNo, expiry, grams, null);
    }

    static StockLine receipt(long item, String lotNo, LocalDate expiry, String grams, String costPerGram) {
        return StockLine.intoLot(MovementType.RECEIPT, lot(item, lotNo, expiry), new BigDecimal(grams), "G",
            costPerGram == null ? null : new BigDecimal(costPerGram));
    }

    static StockLine take(MovementType type, long lotId, String signedGrams) {
        return StockLine.ofLot(type, lotId, new BigDecimal(signedGrams), "G");
    }
}
