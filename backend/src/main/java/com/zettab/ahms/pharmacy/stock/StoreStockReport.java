package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.reports.ReportColumn;
import com.zettab.ahms.reports.ReportDefinition;
import com.zettab.ahms.reports.ReportPeriod;
import com.zettab.ahms.reports.ReportScope;
import com.zettab.ahms.reports.ReportText;
import com.zettab.ahms.security.SqlFragment;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * What Store 1 and Store 2 hold today, batch by batch (AHMS-150). No cost. A keeper sees their own store only. An
 * item with a reorder level and no stock has a row too, so that it shows as low.
 */
@Component
class StoreStockReport implements ReportDefinition {

    /**
     * {@code low} is worked out as the stock view does: usable stock of the item at that store, at or below its level.
     * The window is per item and location, so it never adds one store's stock to the other's.
     */
    private static final String SELECT = "SELECT x.location_code, x.item_id, l.id AS lot_id, l.lot_no, "
        + "l.expiry_date, l.state, coalesce(b.on_hand, 0) AS on_hand, i.code AS item_code, i.name_en, i.name_si, "
        + "i.name_ta, i.base_unit_code, loc.label_en AS store_en, loc.label_si AS store_si, "
        + "loc.label_ta AS store_ta, coalesce(i.active AND coalesce(sum(b.on_hand) FILTER (WHERE "
        + "l.state = 'AVAILABLE' AND l.expiry_date >= ?) OVER (PARTITION BY x.item_id, x.location_code), 0) "
        + "<= r.reorder_level, false) AS low, l.expiry_date < ? AS expired, %s AS expiring "
        + "FROM (SELECT item_id, location_code FROM pharmacy.lot UNION "
        + "SELECT item_id, location_code FROM pharmacy.item_reorder_level) x "
        + "JOIN pharmacy.item i ON i.id = x.item_id "
        + "JOIN pharmacy.stock_location loc ON loc.code = x.location_code "
        + "LEFT JOIN pharmacy.item_reorder_level r ON r.item_id = x.item_id AND r.location_code = x.location_code "
        + "LEFT JOIN (pharmacy.lot l JOIN pharmacy.stock_balance b ON b.lot_id = l.id AND b.on_hand > 0) "
        + "ON l.item_id = x.item_id AND l.location_code = x.location_code "
        + "WHERE l.id IS NOT NULL OR (i.active AND r.reorder_level IS NOT NULL)";

    private final SettingsService settings;

    StoreStockReport(SettingsService settings) {
        this.settings = settings;
    }

    @Override
    public String code() {
        return "store-stock";
    }

    @Override
    public boolean snapshot() {
        return true;
    }

    @Override
    public ReportScope scope() {
        return ReportScope.stores("location_code", Map.of("S1", "store1.view", "S2", "store2.view"));
    }

    @Override
    public List<ReportColumn> columns() {
        return List.of(ReportColumn.text("store"), ReportColumn.text("itemCode"), ReportColumn.text("item"),
            ReportColumn.text("batch"), ReportColumn.text("expiry"), ReportColumn.number("quantity"),
            ReportColumn.text("unit"), ReportColumn.text("note"));
    }

    /** The period of a snapshot is today. */
    @Override
    public SqlFragment select(ReportPeriod period) {
        LocalDate today = period.to();
        List<Object> params = new ArrayList<>(List.of(today, today, today));
        // As the stock view: with no expiry warning set, every batch still in date counts as expiring.
        String expiring = "l.expiry_date >= ?";
        var days = settings.integer(SettingKeys.LIMITS_EXPIRY_WARNING);
        if (days.isPresent()) {
            expiring = "(l.expiry_date >= ? AND l.expiry_date <= ?)";
            params.add(today.plusDays(days.get()));
        }
        return new SqlFragment(SELECT.formatted(expiring), params);
    }

    @Override
    public String orderBy() {
        return "location_code, lower(name_en), item_id, expiry_date, lot_id";
    }

    @Override
    public List<Object> row(ResultSet rs, ReportText text) throws SQLException {
        List<String> notes = new ArrayList<>();
        if (rs.getBoolean("expired")) {
            notes.add(text.label("note.EXPIRED"));
        }
        if (rs.getBoolean("expiring")) {
            notes.add(text.label("note.EXPIRING"));
        }
        String state = rs.getString("state");
        if (state != null && !"AVAILABLE".equals(state)) {
            notes.add(text.label("note.HELD"));
        }
        if (rs.getBoolean("low")) {
            notes.add(text.label("note.LOW"));
        }
        return List.of(
            text.pick(rs.getString("store_en"), rs.getString("store_si"), rs.getString("store_ta")),
            rs.getString("item_code"),
            text.pick(rs.getString("name_en"), rs.getString("name_si"), rs.getString("name_ta")),
            orEmpty(rs.getString("lot_no")),
            orEmpty(rs.getString("expiry_date")),
            rs.getBigDecimal("on_hand"),
            rs.getString("base_unit_code"),
            String.join(", ", notes));
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    @Override
    public String template() {
        return "reports/store-stock.jrxml";
    }
}
