package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.reports.ReportColumn;
import com.zettab.ahms.reports.ReportDefinition;
import com.zettab.ahms.reports.ReportPeriod;
import com.zettab.ahms.reports.ReportScope;
import com.zettab.ahms.reports.ReportText;
import com.zettab.ahms.security.SqlFragment;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Stock movements of Store 1 and Store 2 in a period (AHMS-146). No cost. A keeper sees their own store only. */
@Component
class StoreStockMovementsReport implements ReportDefinition {

    private static final String SELECT = "SELECT s.id, s.event_at, s.movement_type, s.qty, l.location_code, l.lot_no, "
        + "loc.label_en AS store_en, loc.label_si AS store_si, loc.label_ta AS store_ta, "
        + "i.code AS item_code, i.name_en, i.name_si, i.name_ta, i.base_unit_code "
        + "FROM pharmacy.stock_ledger s JOIN pharmacy.lot l ON l.id = s.lot_id "
        + "JOIN pharmacy.item i ON i.id = l.item_id "
        + "JOIN pharmacy.stock_location loc ON loc.code = l.location_code "
        + "WHERE s.event_at >= ? AND s.event_at < ?";

    @Override
    public String code() {
        return "store-stock-movements";
    }

    @Override
    public ReportScope scope() {
        return ReportScope.stores("location_code", Map.of("S1", "store1.view", "S2", "store2.view"));
    }

    @Override
    public List<ReportColumn> columns() {
        return List.of(ReportColumn.dateTime("time"), ReportColumn.text("store"), ReportColumn.text("itemCode"),
            ReportColumn.text("item"), ReportColumn.text("batch"), ReportColumn.text("movement"),
            ReportColumn.number("quantity"), ReportColumn.text("unit"));
    }

    @Override
    public SqlFragment select(ReportPeriod period) {
        return new SqlFragment(SELECT, List.of(period.start().atOffset(ZoneOffset.UTC),
            period.endExclusive().atOffset(ZoneOffset.UTC)));
    }

    @Override
    public String orderBy() {
        return "event_at DESC, id DESC";
    }

    @Override
    public List<Object> row(ResultSet rs, ReportText text) throws SQLException {
        return List.of(
            rs.getObject("event_at", OffsetDateTime.class).toInstant(),
            text.pick(rs.getString("store_en"), rs.getString("store_si"), rs.getString("store_ta")),
            rs.getString("item_code"),
            text.pick(rs.getString("name_en"), rs.getString("name_si"), rs.getString("name_ta")),
            rs.getString("lot_no"),
            text.label("movement." + rs.getString("movement_type")),
            rs.getBigDecimal("qty"),
            rs.getString("base_unit_code"));
    }

    @Override
    public String template() {
        return "reports/store-stock-movements.jrxml";
    }
}
