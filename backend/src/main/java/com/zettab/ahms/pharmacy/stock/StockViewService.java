package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.identity.UserNameService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.pharmacy.LotState;
import com.zettab.ahms.pharmacy.MovementType;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads the stock of one location. It never changes stock ({@code StockService} does) and returns no cost. The caller
 * checks the permission and says which location.
 */
@Service
public class StockViewService {

    /** A stored user id that can name a user; at most 18 digits, so it fits a long. */
    private static final Pattern USER_ID = Pattern.compile("\\d{1,18}");

    /**
     * The items of a location: those it has a batch of, and active ones it has a reorder level for. The only place
     * {@code low} is worked out, so the flag, the list and the count cannot differ. An item with no batch counts as 0.
     * Parameters: today, location, today, location.
     */
    private static final String ITEMS = "SELECT i.id, i.code, i.name_en, i.name_si, i.name_ta, i.base_unit_code, "
        + "coalesce(sum(b.on_hand), 0) AS on_hand, coalesce(sum(b.on_hand) FILTER "
        + "(WHERE l.state = 'AVAILABLE' AND l.expiry_date >= ?), 0) AS usable, r.reorder_level, "
        + "(i.active AND r.reorder_level IS NOT NULL AND coalesce(sum(b.on_hand) FILTER "
        + "(WHERE l.state = 'AVAILABLE' AND l.expiry_date >= ?), 0) <= r.reorder_level) AS low "
        + "FROM pharmacy.item i "
        + "LEFT JOIN pharmacy.lot l ON l.item_id = i.id AND l.location_code = ? "
        + "LEFT JOIN pharmacy.stock_balance b ON b.lot_id = l.id "
        + "LEFT JOIN pharmacy.item_reorder_level r ON r.item_id = i.id AND r.location_code = ? "
        + "WHERE (l.id IS NOT NULL OR (i.active AND r.reorder_level IS NOT NULL))";
    private static final String PER_ITEM = " GROUP BY i.id, r.reorder_level";

    private final JdbcTemplate jdbc;
    private final SettingsService settings;
    private final UserNameService users;
    private final Clock clock;

    StockViewService(JdbcTemplate jdbc, SettingsService settings, UserNameService users, Clock clock) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.users = users;
        this.clock = clock;
    }

    /**
     * @param q       part of the code or of a name in any language; blank means every item
     * @param lowOnly only items at or below their reorder level
     */
    @Transactional(readOnly = true)
    public PageResult<StockItemView> items(String locationCode, String q, boolean lowOnly, PageQuery page) {
        Filter items = itemFilter(locationCode, q, lowOnly);
        long total = count(items);
        List<Object> params = new ArrayList<>(items.params());
        addPage(params, page);
        return PageResult.of(jdbc.query("SELECT *" + items.sql() + " ORDER BY lower(name_en), id LIMIT ? OFFSET ?",
            (rs, n) -> item(rs), params.toArray()), page, total);
    }

    private Filter itemFilter(String locationCode, String q, boolean lowOnly) {
        String sql = ITEMS;
        List<Object> params = itemParams(locationCode);
        if (q != null && !q.isBlank()) {
            sql += " AND strpos(lower(concat_ws(' ', i.code, i.name_en, i.name_si, i.name_ta)), lower(?)) > 0";
            params.add(q.strip());
        }
        return new Filter(" FROM (" + sql + PER_ITEM + ") t" + (lowOnly ? " WHERE low" : ""), params);
    }

    private List<Object> itemParams(String locationCode) {
        LocalDate today = today();
        return new ArrayList<>(List.of(today, today, locationCode, locationCode));
    }

    /** Newest first. The balance is summed over every entry before the page is cut, so each page is right. */
    @Transactional(readOnly = true)
    public PageResult<LedgerEntryView> ledger(String locationCode, long itemId, PageQuery page) {
        requireStockedItem(locationCode, itemId);
        String from = " FROM pharmacy.stock_ledger s JOIN pharmacy.lot l ON l.id = s.lot_id "
            + "WHERE l.item_id = ? AND l.location_code = ?";
        long total = jdbc.queryForObject("SELECT count(*)" + from, Long.class, itemId, locationCode);
        List<Object> params = new ArrayList<>(List.of(itemId, locationCode));
        addPage(params, page);
        List<LedgerEntryView> entries = jdbc.query("SELECT * FROM (SELECT s.id, s.event_at, s.entered_at, s.movement_type, "
            + "s.qty, sum(s.qty) OVER (ORDER BY s.id) AS balance, l.lot_no, l.expiry_date, s.ref_type, s.ref_id, "
            + "s.reverses_id, s.user_id" + from + ") t ORDER BY id DESC LIMIT ? OFFSET ?",
            (rs, n) -> entry(rs), params.toArray());
        return PageResult.of(withNames(entries), page, total);
    }

    /** Replaces each stored user id with that user's name, asked for once per page. */
    private List<LedgerEntryView> withNames(List<LedgerEntryView> entries) {
        Map<Long, String> names = users.names(entries.stream().map(entry -> userId(entry.by()))
            .filter(Objects::nonNull).distinct().toList());
        return entries.stream().map(entry -> {
            Long id = userId(entry.by());
            return id == null || !names.containsKey(id) ? entry : entry.withBy(names.get(id));
        }).toList();
    }

    private static Long userId(String stored) {
        return USER_ID.matcher(stored).matches() ? Long.valueOf(stored) : null;
    }

    @Transactional(readOnly = true)
    public ItemLotsView lots(String locationCode, long itemId) {
        LocalDate today = today();
        LocalDate warnUpTo = warnUpTo(today, warningDays());
        StockItemView item = requireStockedItem(locationCode, itemId);
        List<LotView> lots = jdbc.query("SELECT l.id, l.lot_no, l.expiry_date, l.state, b.on_hand "
            + "FROM pharmacy.lot l JOIN pharmacy.stock_balance b ON b.lot_id = l.id "
            + "WHERE l.item_id = ? AND l.location_code = ? AND b.on_hand > 0 ORDER BY l.expiry_date, l.id",
            (rs, n) -> {
                LocalDate expiry = rs.getObject("expiry_date", LocalDate.class);
                boolean expired = expiry.isBefore(today);
                return new LotView(rs.getLong("id"), rs.getString("lot_no"), expiry,
                    LotState.valueOf(rs.getString("state")), rs.getBigDecimal("on_hand"), expired,
                    !expired && (warnUpTo == null || !expiry.isAfter(warnUpTo)));
            }, itemId, locationCode);
        return new ItemLotsView(item, lots);
    }

    /** Batches with stock that have expired or expire soon, whatever their state, earliest expiry first. */
    @Transactional(readOnly = true)
    public PageResult<AlertLotView> alertLots(String locationCode, AlertStatus status, PageQuery page) {
        LocalDate today = today();
        Filter filter = expiryFilter(locationCode, status, today, warnUpTo(today, warningDays()));
        long total = count(filter);
        List<Object> params = new ArrayList<>(filter.params());
        addPage(params, page);
        return PageResult.of(jdbc.query("SELECT i.id AS item_id, i.code, i.name_en, i.name_si, i.name_ta, "
            + "i.base_unit_code, l.id AS lot_id, l.lot_no, l.expiry_date, l.state, b.on_hand" + filter.sql()
            + " ORDER BY l.expiry_date, l.id LIMIT ? OFFSET ?", (rs, n) -> alertLot(rs), params.toArray()),
            page, total);
    }

    @Transactional(readOnly = true)
    public StockAlertsView alerts(String locationCode) {
        LocalDate today = today();
        Optional<Integer> days = warningDays();
        LocalDate warnUpTo = warnUpTo(today, days);
        return new StockAlertsView(today, days.orElse(null),
            count(expiryFilter(locationCode, AlertStatus.EXPIRED, today, warnUpTo)),
            count(expiryFilter(locationCode, AlertStatus.EXPIRING, today, warnUpTo)),
            count(itemFilter(locationCode, null, true)));
    }

    private StockItemView requireStockedItem(String locationCode, long itemId) {
        List<Object> params = itemParams(locationCode);
        params.add(itemId);
        return jdbc.query(ITEMS + " AND i.id = ?" + PER_ITEM, (rs, n) -> item(rs), params.toArray())
            .stream().findFirst().orElseThrow(StockItemNotFoundException::new);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), NumberSequenceService.HOSPITAL_ZONE);
    }

    private Optional<Integer> warningDays() {
        return settings.integer(SettingKeys.LIMITS_EXPIRY_WARNING);
    }

    /** Null when the setting is not set: every unexpired batch is then flagged, as {@code StockService.pick} does. */
    private static LocalDate warnUpTo(LocalDate today, Optional<Integer> days) {
        return days.map(today::plusDays).orElse(null);
    }

    private static Filter expiryFilter(String locationCode, AlertStatus status, LocalDate today, LocalDate warnUpTo) {
        String sql = " FROM pharmacy.lot l JOIN pharmacy.stock_balance b ON b.lot_id = l.id "
            + "JOIN pharmacy.item i ON i.id = l.item_id WHERE l.location_code = ? AND b.on_hand > 0";
        List<Object> params = new ArrayList<>(List.of(locationCode, today));
        if (status == AlertStatus.EXPIRED) {
            return new Filter(sql + " AND l.expiry_date < ?", params);
        }
        sql += " AND l.expiry_date >= ?";
        if (warnUpTo != null) {
            sql += " AND l.expiry_date <= ?";
            params.add(warnUpTo);
        }
        return new Filter(sql, params);
    }

    private long count(Filter filter) {
        return jdbc.queryForObject("SELECT count(*)" + filter.sql(), Long.class, filter.params().toArray());
    }

    private static void addPage(List<Object> params, PageQuery page) {
        params.add(page.size());
        params.add((long) page.page() * page.size());
    }

    private static StockItemView item(ResultSet rs) throws SQLException {
        return new StockItemView(rs.getLong("id"), rs.getString("code"), rs.getString("name_en"),
            rs.getString("name_si"), rs.getString("name_ta"), rs.getString("base_unit_code"),
            rs.getBigDecimal("on_hand"), rs.getBigDecimal("usable"),
            rs.getBigDecimal("reorder_level"), rs.getBoolean("low"));
    }

    private static LedgerEntryView entry(ResultSet rs) throws SQLException {
        return new LedgerEntryView(rs.getLong("id"), rs.getObject("event_at", OffsetDateTime.class).toInstant(),
            rs.getObject("entered_at", OffsetDateTime.class).toInstant(),
            MovementType.valueOf(rs.getString("movement_type")), rs.getBigDecimal("qty"),
            rs.getBigDecimal("balance"), rs.getString("lot_no"), rs.getObject("expiry_date", LocalDate.class),
            rs.getString("ref_type"), rs.getString("ref_id"), rs.getObject("reverses_id", Long.class),
            rs.getString("user_id"));
    }

    private static AlertLotView alertLot(ResultSet rs) throws SQLException {
        return new AlertLotView(rs.getLong("item_id"), rs.getString("code"), rs.getString("name_en"),
            rs.getString("name_si"), rs.getString("name_ta"), rs.getString("base_unit_code"), rs.getLong("lot_id"),
            rs.getString("lot_no"), rs.getObject("expiry_date", LocalDate.class),
            LotState.valueOf(rs.getString("state")), rs.getBigDecimal("on_hand"));
    }

    private record Filter(String sql, List<Object> params) {
    }
}
