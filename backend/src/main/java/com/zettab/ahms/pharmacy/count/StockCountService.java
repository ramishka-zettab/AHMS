package com.zettab.ahms.pharmacy.count;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.pharmacy.MovementType;
import com.zettab.ahms.pharmacy.StockLine;
import com.zettab.ahms.pharmacy.StockMath;
import com.zettab.ahms.pharmacy.StockPosting;
import com.zettab.ahms.pharmacy.StockService;
import com.zettab.ahms.refdata.RefItem;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.ScopeSql;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.security.SqlFragment;
import com.zettab.ahms.security.StoreAccess;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock counts (AHMS-109): the only way a {@code COUNT_ADJUSTMENT} is posted. See docs/modules/M05-stock.md.
 *
 * <p>Scope: counting in a store needs the count permission and full access to it; the counter has no store-scope
 * level, so the full permission is enough there. Approving needs sight of the store.
 */
@Service
public class StockCountService {

    static final String COUNTER = "PH";
    static final String APPROVE_PERMISSION = "stock.count.approve";

    private static final String ENTITY = "pharmacy.stock_count";
    private static final String REF_TYPE = "STOCK_COUNT";
    private static final String REASON_LIST = "count_difference_reason";
    private static final BigDecimal PERCENT = BigDecimal.valueOf(100);
    private static final String LAST_ENTRY = "(SELECT max(s.id) FROM pharmacy.stock_ledger s WHERE s.lot_id = "
        + "c.lot_id)";
    private static final String HEADER_COLUMNS = "id, location_code, status, blind, started_at, finished_at, "
        + "approved_at, lock_version";

    private final JdbcTemplate jdbc;
    private final StockService stock;
    private final SettingsService settings;
    private final ReferenceDataService referenceData;
    private final AuditService audit;
    private final Clock clock;

    StockCountService(JdbcTemplate jdbc, StockService stock, SettingsService settings,
                      ReferenceDataService referenceData, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.stock = stock;
        this.settings = settings;
        this.referenceData = referenceData;
        this.audit = audit;
        this.clock = clock;
    }

    // --- counting

    @Transactional
    public StockCountView start(String location, String permission, boolean blind, AhmsPrincipal who, String ip) {
        require(location, StoreAccess.WRITE, permission, who);
        List<Long> added = jdbc.queryForList("INSERT INTO pharmacy.stock_count (location_code, blind, started_by, "
            + "started_at) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING RETURNING id", Long.class, location, blind,
            who.userId(), now());
        if (added.isEmpty()) {
            throw new StockCountConflictException("this location has an unfinished count");
        }
        long id = added.get(0);
        // Expired and held lots are on the shelf too. A retired lot holds nothing.
        int lines = jdbc.update("INSERT INTO pharmacy.stock_count_line (stock_count_id, lot_id, qty_expected) "
            + "SELECT ?, l.id, b.on_hand FROM pharmacy.lot l JOIN pharmacy.stock_balance b ON b.lot_id = l.id "
            + "WHERE l.location_code = ? AND l.retired_at IS NULL AND b.on_hand > 0", id, location);
        if (lines == 0) {
            throw new StockCountConflictException("there is no stock to count");
        }
        record(who, ip, "STOCK_COUNT_STARTED", id);
        return view(id, false);
    }

    @Transactional(readOnly = true)
    public PageResult<StockCountView> list(String location, String permission, PageQuery page, AhmsPrincipal who) {
        require(location, StoreAccess.READ, permission, who);
        return page(" WHERE location_code = ?", new ArrayList<>(List.of(location)), page);
    }

    @Transactional(readOnly = true)
    public StockCountView get(String location, String permission, long id, AhmsPrincipal who) {
        require(location, StoreAccess.READ, permission, who);
        requireAt(location, id);
        return view(id, false);
    }

    @Transactional
    public StockCountView save(String location, String permission, long id, StockCountRequests.Lines body,
                               AhmsPrincipal who) {
        require(location, StoreAccess.WRITE, permission, who);
        requireAt(location, id);
        require(lock(id), body.lockVersion(), StockCountStatus.OPEN);
        Set<Long> seen = new HashSet<>();
        Set<String> reasons = reasons();
        for (StockCountRequests.Counted line : body.lines()) {
            List<Long> item = jdbc.queryForList("SELECT l.item_id FROM pharmacy.stock_count_line c "
                + "JOIN pharmacy.lot l ON l.id = c.lot_id WHERE c.id = ? AND c.stock_count_id = ?", Long.class,
                line.lineId(), id);
            if (item.isEmpty() || !seen.add(line.lineId())) {
                throw invalid("lines.lineId", "Invalid");
            }
            if (line.reasonCode() != null && !reasons.contains(line.reasonCode())) {
                throw invalid("lines.reasonCode", "Invalid");
            }
            if (line.qtyCounted() == null) {
                jdbc.update("UPDATE pharmacy.stock_count_line SET difference_reason_code = ? WHERE id = ?",
                    line.reasonCode(), line.lineId());
                continue;
            }
            // One statement, so the quantity and the last entry are read from the same moment.
            jdbc.update("UPDATE pharmacy.stock_count_line c SET qty_counted = ?, difference_reason_code = ?, "
                + "qty_expected = (SELECT b.on_hand FROM pharmacy.stock_balance b WHERE b.lot_id = c.lot_id), "
                + "counted_ledger_id = " + LAST_ENTRY + " WHERE c.id = ?",
                base(item.get(0), line.qtyCounted(), line.unitCode()), line.reasonCode(), line.lineId());
        }
        jdbc.update("UPDATE pharmacy.stock_count SET lock_version = lock_version + 1 WHERE id = ?", id);
        if (body.lines().stream().anyMatch(line -> line.qtyCounted() != null)) {
            jdbc.update("UPDATE pharmacy.stock_count SET counted_by = array_append(counted_by, ?::varchar) "
                + "WHERE id = ? AND NOT (?::varchar = ANY(counted_by))", who.userId(), id, who.userId());
        }
        return view(id, false);
    }

    @Transactional
    public StockCountView finish(String location, String permission, long id, long lockVersion, AhmsPrincipal who,
                                 String ip) {
        require(location, StoreAccess.WRITE, permission, who);
        requireAt(location, id);
        require(lock(id), lockVersion, StockCountStatus.OPEN);
        List<Row> rows = rows(id);
        if (rows.stream().anyMatch(row -> row.counted() == null)) {
            throw invalid("lines.qtyCounted", "NotNull");
        }
        stock.holdLots(rows.stream().map(Row::lotId).toList());
        if (rows(id).stream().anyMatch(Row::moved)) {
            throw new StockCountConflictException("stock moved after it was counted: count those lines again");
        }
        Set<String> reasons = reasons();
        List<FieldIssue> missing = rows.stream()
            .filter(row -> row.difference().signum() != 0 && !reasons.contains(row.reason()))
            .map(row -> FieldIssue.of("lines." + row.lineId() + ".reasonCode", "NotBlank"))
            .toList();
        if (!missing.isEmpty()) {
            throw new InvalidInputException(missing);
        }
        BigDecimal labelled = tolerance(SettingKeys.LIMITS_COUNT_TOLERANCE_LABELLED);
        BigDecimal raw = tolerance(SettingKeys.LIMITS_COUNT_TOLERANCE_RAW);
        boolean within = rows.stream().allMatch(row -> row.difference().abs().multiply(PERCENT)
            .compareTo(row.expected().multiply(row.rawMaterial() ? raw : labelled)) <= 0);
        StockCountStatus next = within ? StockCountStatus.POSTED : StockCountStatus.AWAITING_APPROVAL;
        if (within) {
            post(id, rows, who);
        }
        jdbc.update("UPDATE pharmacy.stock_count SET status = ?, finished_by = ?, finished_at = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?", next.name(), who.userId(), now(), id);
        record(who, ip, within ? "STOCK_COUNT_POSTED" : "STOCK_COUNT_SUBMITTED", id);
        return view(id, false);
    }

    @Transactional
    public StockCountView cancel(String location, String permission, long id, long lockVersion, AhmsPrincipal who,
                                 String ip) {
        require(location, StoreAccess.WRITE, permission, who);
        requireAt(location, id);
        // A finished count above tolerance is the approver's to decide: the counter cannot withdraw it.
        require(lock(id), lockVersion, StockCountStatus.OPEN);
        close(id, "STOCK_COUNT_CANCELLED", who, ip);
        return view(id, false);
    }

    // --- approving

    @Transactional(readOnly = true)
    public PageResult<StockCountView> awaiting(PageQuery page, AhmsPrincipal who) {
        SqlFragment stores = ScopeSql.storeIn("location_code", DataScope.of(who), StoreAccess.READ,
            APPROVE_PERMISSION);
        List<Object> params = new ArrayList<>(stores.params());
        params.add(COUNTER);
        params.add(StockCountStatus.AWAITING_APPROVAL.name());
        return page(" WHERE (" + stores.sql() + " OR location_code = ?) AND status = ?", params, page);
    }

    @Transactional(readOnly = true)
    public StockCountView review(long id, AhmsPrincipal who) {
        requireReviewable(id, who);
        return view(id, true);
    }

    @Transactional
    public StockCountView approve(long id, long lockVersion, AhmsPrincipal who, String ip) {
        lockForDecision(id, lockVersion, who);
        // The difference was true when it was counted, so what moved since does not change it. The ledger refuses
        // it if a lot no longer holds enough.
        post(id, rows(id), who);
        jdbc.update("UPDATE pharmacy.stock_count SET status = 'POSTED', approved_by = ?, approved_at = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?", who.userId(), now(), id);
        record(who, ip, "STOCK_COUNT_APPROVED", id);
        return view(id, true);
    }

    @Transactional
    public StockCountView reject(long id, long lockVersion, AhmsPrincipal who, String ip) {
        lockForDecision(id, lockVersion, who);
        close(id, "STOCK_COUNT_REJECTED", who, ip);
        return view(id, true);
    }

    // --- access

    private static void require(String location, StoreAccess access, String permission, AhmsPrincipal who) {
        DataScope scope = DataScope.of(who);
        if (!COUNTER.equals(location)) {
            scope.requireStore(location, access, permission);
        } else if (access == StoreAccess.WRITE && (!scope.holds(permission) || scope.ownRecordsOnly(permission))) {
            throw new ScopeViolationException("the pharmacy counter is outside the user's scope");
        }
    }

    /** A count of another location does not exist for these paths. */
    private void requireAt(String location, long id) {
        if (jdbc.queryForObject("SELECT count(*) FROM pharmacy.stock_count WHERE id = ? AND location_code = ?",
                Long.class, id, location) == 0) {
            throw new StockCountNotFoundException();
        }
    }

    private void requireReviewable(long id, AhmsPrincipal who) {
        String location = jdbc.queryForList("SELECT location_code FROM pharmacy.stock_count WHERE id = ?",
            String.class, id).stream().findFirst().orElseThrow(StockCountNotFoundException::new);
        if (!COUNTER.equals(location)) {
            DataScope.of(who).requireStore(location, StoreAccess.READ, APPROVE_PERMISSION);
        }
    }

    /**
     * Deciding needs a full grant, and a second person: nobody decides a count they started, finished or entered a
     * quantity in. Who did is read after the lock, so a finish running at the same moment is seen.
     */
    private void lockForDecision(long id, long lockVersion, AhmsPrincipal who) {
        requireReviewable(id, who);
        if (DataScope.of(who).ownRecordsOnly(APPROVE_PERMISSION)) {
            throw new ScopeViolationException("a limited grant cannot decide a stock count");
        }
        require(lock(id), lockVersion, StockCountStatus.AWAITING_APPROVAL);
        if (jdbc.queryForObject("SELECT count(*) FROM pharmacy.stock_count WHERE id = ? AND (started_by = ? "
                + "OR finished_by = ? OR ?::varchar = ANY(counted_by))", Long.class, id, who.userId(), who.userId(),
                who.userId()) > 0) {
            throw new StockCountConflictException("someone who did not count must decide");
        }
    }

    // --- shared

    private void close(long id, String action, AhmsPrincipal who, String ip) {
        jdbc.update("UPDATE pharmacy.stock_count SET status = 'CANCELLED', lock_version = lock_version + 1 "
            + "WHERE id = ?", id);
        record(who, ip, action, id);
    }

    private void post(long id, List<Row> rows, AhmsPrincipal who) {
        List<StockLine> movements = rows.stream()
            .filter(row -> row.difference().signum() != 0)
            .map(row -> StockLine.ofLot(MovementType.COUNT_ADJUSTMENT, row.lotId(), row.difference(),
                row.baseUnit()))
            .toList();
        if (!movements.isEmpty()) {
            stock.post(new StockPosting("stock-count-" + id, REF_TYPE, String.valueOf(id), who.userId(), null,
                movements));
        }
    }

    private Header lock(long id) {
        return jdbc.queryForObject("SELECT status, lock_version FROM pharmacy.stock_count WHERE id = ? FOR UPDATE",
            (rs, n) -> new Header(StockCountStatus.valueOf(rs.getString(1)), rs.getLong(2)), id);
    }

    private static void require(Header header, long lockVersion, StockCountStatus... allowed) {
        if (!List.of(allowed).contains(header.status())) {
            throw new StockCountConflictException("not possible for a " + header.status() + " count");
        }
        if (header.lockVersion() != lockVersion) {
            throw new StockCountConflictException("changed by someone else");
        }
    }

    private List<Row> rows(long id) {
        return jdbc.query("SELECT c.id, c.lot_id, l.item_id, i.name_en, l.lot_no, l.expiry_date, i.base_unit_code, "
            + "c.qty_expected, c.qty_counted, c.difference_reason_code, "
            + "c.counted_ledger_id IS DISTINCT FROM " + LAST_ENTRY + " AS moved, "
            + "EXISTS (SELECT 1 FROM pharmacy.raw_material m WHERE m.item_id = l.item_id) AS raw "
            + "FROM pharmacy.stock_count_line c JOIN pharmacy.lot l ON l.id = c.lot_id "
            + "JOIN pharmacy.item i ON i.id = l.item_id WHERE c.stock_count_id = ? "
            + "ORDER BY i.name_en, l.expiry_date, c.lot_id",
            (rs, n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                rs.getObject(6, LocalDate.class), rs.getString(7), rs.getBigDecimal(8), rs.getBigDecimal(9),
                rs.getString(10), rs.getBigDecimal(9) != null && rs.getBoolean(11), rs.getBoolean(12)), id);
    }

    /**
     * @param approver the approval paths: they see the figures of a finished count. The counting paths keep a blind
     *                 count hidden until it is posted, or its figures could be typed into the next count
     */
    private StockCountView view(long id, boolean approver) {
        StockCountView header = jdbc.queryForObject("SELECT " + HEADER_COLUMNS + " FROM pharmacy.stock_count "
            + "WHERE id = ?", (rs, n) -> header(rs), id);
        boolean open = header.status() == StockCountStatus.OPEN;
        boolean hidden = header.blind() && (open || !approver && header.status() != StockCountStatus.POSTED);
        // The approver is told what moved since it was counted, in case the difference has been explained since.
        boolean flagMoved = open || approver && header.status() == StockCountStatus.AWAITING_APPROVAL;
        List<StockCountView.Line> lines = rows(id).stream()
            .map(row -> new StockCountView.Line(row.lineId(), row.lotId(), row.itemId(), row.itemName(), row.lotNo(),
                row.expiry(), row.baseUnit(), hidden ? null : row.expected(), row.counted(),
                hidden || row.counted() == null ? null : row.difference(), row.reason(), flagMoved && row.moved()))
            .toList();
        return new StockCountView(header.id(), header.location(), header.status(), header.blind(), header.startedAt(),
            header.finishedAt(), header.approvedAt(), header.lockVersion(), lines);
    }

    private PageResult<StockCountView> page(String where, List<Object> params, PageQuery page) {
        long total = jdbc.queryForObject("SELECT count(*) FROM pharmacy.stock_count" + where, Long.class,
            params.toArray());
        params.add(page.size());
        params.add((long) page.page() * page.size());
        List<StockCountView> items = jdbc.query("SELECT " + HEADER_COLUMNS + " FROM pharmacy.stock_count" + where
            + " ORDER BY id DESC LIMIT ? OFFSET ?", (rs, n) -> header(rs), params.toArray());
        return PageResult.of(items, page, total);
    }

    private static StockCountView header(ResultSet rs) throws SQLException {
        return new StockCountView(rs.getLong("id"), rs.getString("location_code"),
            StockCountStatus.valueOf(rs.getString("status")), rs.getBoolean("blind"),
            instant(rs.getTimestamp("started_at")), instant(rs.getTimestamp("finished_at")),
            instant(rs.getTimestamp("approved_at")), rs.getLong("lock_version"), List.of());
    }

    // --- input

    private Set<String> reasons() {
        return referenceData.activeSnapshot().lists().stream()
            .filter(list -> list.key().equals(REASON_LIST))
            .flatMap(list -> list.items().stream())
            .map(RefItem::code)
            .collect(Collectors.toSet());
    }

    /** Not set means no difference is allowed: asking for approval too often is safer than not at all. */
    private BigDecimal tolerance(String key) {
        return settings.decimal(key).orElse(BigDecimal.ZERO);
    }

    /** Zero or more, converted exactly to the item's base unit. */
    private BigDecimal base(long itemId, BigDecimal qty, String unitCode) {
        BigDecimal factor = jdbc.queryForList("SELECT factor_to_base FROM pharmacy.item_unit_conversion "
            + "WHERE item_id = ? AND unit_code = ?", BigDecimal.class, itemId, unitCode)
            .stream().findFirst().orElseThrow(() -> invalid("lines.unitCode", "Invalid"));
        if (qty.signum() < 0) {
            throw invalid("lines.qtyCounted", "Min");
        }
        return StockMath.toBase(qty, factor).orElseThrow(() -> invalid("lines.qtyCounted", "Digits"));
    }

    private void record(AhmsPrincipal who, String ip, String action, long id) {
        audit.record(new AuditEvent(who.userId(), null, ip, action, ENTITY, String.valueOf(id), null, null, null));
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    private static Instant instant(Timestamp at) {
        return at == null ? null : at.toInstant();
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    private record Header(StockCountStatus status, long lockVersion) {
    }

    private record Row(long lineId, long lotId, long itemId, String itemName, String lotNo, LocalDate expiry,
                       String baseUnit, BigDecimal expected, BigDecimal counted, String reason, boolean moved,
                       boolean rawMaterial) {

        BigDecimal difference() {
            return Objects.requireNonNullElse(counted, expected).subtract(expected);
        }
    }
}
