package com.zettab.ahms.pharmacy;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.ScopeSql;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.security.SqlFragment;
import com.zettab.ahms.security.StoreAccess;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transfer documents (AHMS-105): Store 1 or Store 2 sends to the pharmacy counter. Stock leaves the sender at issue
 * and reaches the counter at receipt, both through {@link StockService}. See docs/modules/M05-stock.md.
 *
 * <p>Scope: the sender's side needs full store access there. The counter has no store-scope level, so acting for it
 * needs the counter's own receiving permission as well as the transfer one.
 */
@Service
public class TransferService {

    private static final String COUNTER = "PH";
    static final Set<String> SENDERS = Set.of("S1", "S2");
    private static final String COUNTER_PERMISSION = "inventory.receive";
    private static final String ISSUE_PERMISSION = "transfer.issue";
    private static final String READ_PERMISSION = "transfer.receive";
    private static final String NUMBER_TYPE = "TRANSFER";
    private static final String ENTITY = "pharmacy.transfer";
    /** The width of {@code pharmacy.lot.lot_no}. */
    private static final int LOT_NO_MAX = 60;

    private final JdbcTemplate jdbc;
    private final StockService stock;
    private final NumberSequenceService numbers;
    private final AuditService audit;
    private final Clock clock;

    TransferService(JdbcTemplate jdbc, StockService stock, NumberSequenceService numbers, AuditService audit,
                    Clock clock) {
        this.jdbc = jdbc;
        this.stock = stock;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public TransferView request(TransferRequests.Create body, AhmsPrincipal who, String ip) {
        if (!SENDERS.contains(body.fromLocation())) {
            throw invalid("fromLocation", "Invalid");
        }
        if (!COUNTER.equals(body.toLocation())) {
            throw invalid("toLocation", "Invalid");
        }
        requireCounter(who);
        Map<Long, BigDecimal> wanted = wanted(body.lines());

        List<Long> earlier = jdbc.queryForList("SELECT id FROM pharmacy.transfer WHERE request_key = ?", Long.class,
            body.requestKey());
        if (!earlier.isEmpty()) {
            return sameRequest(earlier.get(0), body, wanted, who);
        }
        // Waits for a twin request still being saved, then adds nothing and returns no row.
        List<Long> added = jdbc.queryForList("INSERT INTO pharmacy.transfer (transfer_no, request_key, "
            + "from_location_code, to_location_code, requested_by, requested_at) VALUES (?, ?, ?, ?, ?, ?) "
            + "ON CONFLICT (request_key) DO NOTHING RETURNING id", Long.class, numbers.next(NUMBER_TYPE),
            body.requestKey(), body.fromLocation(), body.toLocation(), who.userId(), now());
        if (added.isEmpty()) {
            long twin = jdbc.queryForObject("SELECT id FROM pharmacy.transfer WHERE request_key = ?", Long.class,
                body.requestKey());
            return sameRequest(twin, body, wanted, who);
        }
        long id = added.get(0);
        wanted.forEach((item, qty) -> jdbc.update(
            "INSERT INTO pharmacy.transfer_line (transfer_id, item_id, qty_requested) VALUES (?, ?, ?)", id, item,
            qty));
        record(who, ip, "TRANSFER_REQUESTED", id);
        return view(id);
    }

    @Transactional
    public TransferView issue(long id, TransferRequests.Issue body, AhmsPrincipal who, String ip) {
        Header header = lock(id, who);
        DataScope.of(who).requireStore(header.from(), StoreAccess.WRITE, ISSUE_PERMISSION);
        require(header, body.lockVersion(), TransferStatus.REQUESTED);

        Map<Long, LineRow> lines = lines(id);
        Map<Long, BigDecimal> sending = new LinkedHashMap<>();
        for (TransferRequests.Sent sent : body.lines()) {
            LineRow line = lines.get(sent.lineId());
            if (line == null || sending.containsKey(sent.lineId())) {
                throw invalid("lines.lineId", "Invalid");
            }
            BigDecimal qty = base(line.itemId(), sent.qty(), sent.unitCode(), "lines", "qty");
            if (qty.compareTo(line.requested()) > 0) {
                throw invalid("lines.qty", "Max");
            }
            sending.put(sent.lineId(), qty);
        }
        if (sending.size() != lines.size()) {
            throw invalid("lines", "Size");
        }
        if (sending.values().stream().allMatch(qty -> qty.signum() == 0)) {
            throw invalid("lines.qty", "Min");
        }

        List<Drawn> drawn = new ArrayList<>();
        List<StockLine> movements = new ArrayList<>();
        sending.forEach((lineId, qty) -> {
            if (qty.signum() == 0) {
                return;
            }
            LineRow line = lines.get(lineId);
            Pick pick = stock.pick(line.itemId(), header.from(), qty, line.baseUnit());
            if (pick.shortfall().signum() > 0) {
                throw new TransferConflictException("not enough usable stock");
            }
            for (PickedLot lot : pick.lots()) {
                drawn.add(new Drawn(lineId, line.itemId(), lot.lotId(), lot.qty()));
                movements.add(StockLine.ofLot(MovementType.TRANSFER_OUT, lot.lotId(), lot.qty().negate(),
                    line.baseUnit()));
            }
        });
        stock.post(new StockPosting(issueKey(id), "TRANSFER", String.valueOf(id), who.userId(), null, movements));
        drawn.forEach(d -> jdbc.update("INSERT INTO pharmacy.transfer_line_lot (transfer_line_id, lot_id, item_id, "
            + "qty_issued) VALUES (?, ?, ?, ?)", d.lineId(), d.lotId(), d.itemId(), d.qty()));

        boolean complete = lines.values().stream()
            .allMatch(line -> line.requested().compareTo(sending.get(line.id())) == 0);
        jdbc.update("UPDATE pharmacy.transfer SET status = ?, issued_by = ?, issued_at = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?",
            (complete ? TransferStatus.ISSUED : TransferStatus.PART_ISSUED).name(), who.userId(), now(), id);
        record(who, ip, "TRANSFER_ISSUED", id);
        return view(id);
    }

    @Transactional
    public TransferView receive(long id, TransferRequests.Receive body, AhmsPrincipal who, String ip) {
        Header header = lock(id, who);
        requireCounter(who);
        require(header, body.lockVersion(), TransferStatus.ISSUED, TransferStatus.PART_ISSUED);

        Map<LotKey, Issued> issued = issued(id);
        Set<LotKey> confirmed = new HashSet<>();
        List<StockLine> movements = new ArrayList<>();
        boolean variance = false;
        for (TransferRequests.Arrived arrived : body.lots()) {
            LotKey key = new LotKey(arrived.lineId(), arrived.lotId());
            Issued lot = issued.get(key);
            if (lot == null || !confirmed.add(key)) {
                throw invalid("lots.lotId", "Invalid");
            }
            BigDecimal received = base(lot.itemId(), arrived.qtyReceived(), arrived.unitCode(), "lots",
                "qtyReceived");
            BigDecimal damaged = base(lot.itemId(), arrived.qtyDamaged(), arrived.unitCode(), "lots",
                "qtyDamaged");
            if (received.compareTo(lot.qty()) > 0) {
                throw invalid("lots.qtyReceived", "Max");
            }
            if (damaged.compareTo(received) > 0) {
                throw invalid("lots.qtyDamaged", "Max");
            }
            jdbc.update("UPDATE pharmacy.transfer_line_lot SET qty_received = ?, qty_damaged = ? "
                + "WHERE transfer_line_id = ? AND lot_id = ?", received, damaged, key.lineId(), key.lotId());
            BigDecimal missing = lot.qty().subtract(received);
            if (missing.signum() > 0 || damaged.signum() > 0) {
                jdbc.update("INSERT INTO pharmacy.transfer_variance (transfer_line_id, lot_id, qty_short, "
                    + "qty_damaged, recorded_by, recorded_at) VALUES (?, ?, ?, ?, ?, ?)", key.lineId(), key.lotId(),
                    missing, damaged, who.userId(), now());
                variance = true;
            }
            BigDecimal usable = received.subtract(damaged);
            if (usable.signum() > 0) {
                // The sender's state goes with the goods, so a lot held since issue does not arrive released.
                NewLot arriving = new NewLot(lot.itemId(), header.to(), arrivalLotNo(header, lot, key.lotId()),
                    lot.expiry(), lot.state());
                movements.add(StockLine.intoLot(MovementType.TRANSFER_IN, arriving, usable, lot.baseUnit(),
                    lot.unitCost()));
            }
        }
        if (confirmed.size() != issued.size()) {
            throw invalid("lots", "Size");
        }
        if (!movements.isEmpty()) {
            stock.post(new StockPosting("transfer-" + id + "-receive", "TRANSFER", String.valueOf(id), who.userId(),
                null, movements));
        }
        jdbc.update("UPDATE pharmacy.transfer SET status = 'RECEIVED', received_by = ?, received_at = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?", who.userId(), now(), id);
        record(who, ip, "TRANSFER_RECEIVED", id);
        if (variance) {
            record(who, ip, "TRANSFER_VARIANCE_RECORDED", id);
        }
        return view(id);
    }

    @Transactional
    public TransferView reject(long id, TransferRequests.Reject body, AhmsPrincipal who, String ip) {
        Header header = lock(id, who);
        DataScope.of(who).requireStore(header.from(), StoreAccess.WRITE, ISSUE_PERMISSION);
        require(header, body.lockVersion(), TransferStatus.REQUESTED);
        // @NotBlank lets other kinds of white space through, which strip() then removes.
        String reason = body.reason().strip();
        if (reason.isEmpty()) {
            throw invalid("reason", "NotBlank");
        }
        jdbc.update("UPDATE pharmacy.transfer SET status = 'REJECTED', reject_reason = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?", reason, id);
        record(who, ip, "TRANSFER_REJECTED", id);
        return view(id);
    }

    @Transactional
    public TransferView cancel(long id, TransferRequests.Cancel body, AhmsPrincipal who, String ip) {
        Header header = lock(id, who);
        requireCounter(who);
        require(header, body.lockVersion(), TransferStatus.REQUESTED);
        jdbc.update("UPDATE pharmacy.transfer SET status = 'CANCELLED', lock_version = lock_version + 1 "
            + "WHERE id = ?", id);
        record(who, ip, "TRANSFER_CANCELLED", id);
        return view(id);
    }

    @Transactional(readOnly = true)
    public TransferView get(long id, AhmsPrincipal who) {
        requireVisible(id, who);
        return view(id);
    }

    /** @param from only transfers of this sending store; null for every one the caller may see */
    @Transactional(readOnly = true)
    public PageResult<TransferView> list(TransferStatus status, String from, PageQuery page, AhmsPrincipal who) {
        if (from != null && !SENDERS.contains(from)) {
            throw invalid("from", "Invalid");
        }
        // Naming a store is asking for it: refused without the store. The counter receives from both.
        if (from != null && !actsForCounter(who)) {
            DataScope.of(who).requireStore(from, StoreAccess.READ, READ_PERMISSION);
        }
        SqlFragment visible = visible(who);
        String where = " WHERE (" + visible.sql() + ")";
        List<Object> params = new ArrayList<>(visible.params());
        if (from != null) {
            where += " AND from_location_code = ?";
            params.add(from);
        }
        if (status != null) {
            where += " AND status = ?";
            params.add(status.name());
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM pharmacy.transfer" + where, Long.class,
            params.toArray());
        params.add(page.size());
        params.add((long) page.page() * page.size());
        List<TransferView> items = jdbc.queryForList("SELECT id FROM pharmacy.transfer" + where
            + " ORDER BY id DESC LIMIT ? OFFSET ?", Long.class, params.toArray()).stream().map(this::view).toList();
        return PageResult.of(items, page, total);
    }

    // --- access

    private static boolean actsForCounter(AhmsPrincipal who) {
        return who.holds(COUNTER_PERMISSION);
    }

    private static void requireCounter(AhmsPrincipal who) {
        if (!actsForCounter(who)) {
            throw new ScopeViolationException("the pharmacy counter is outside the user's scope");
        }
    }

    /** Transfers from a store the user may read, and the counter's own when the user works there. */
    private static SqlFragment visible(AhmsPrincipal who) {
        SqlFragment stores = ScopeSql.storeIn("from_location_code", DataScope.of(who), StoreAccess.READ,
            READ_PERMISSION);
        if (!actsForCounter(who)) {
            return stores;
        }
        List<Object> params = new ArrayList<>(stores.params());
        params.add(COUNTER);
        return new SqlFragment(stores.sql() + " OR to_location_code = ?", params);
    }

    private void requireVisible(long id, AhmsPrincipal who) {
        SqlFragment visible = visible(who);
        List<Object> params = new ArrayList<>(visible.params());
        params.add(id);
        if (jdbc.queryForObject("SELECT count(*) FROM pharmacy.transfer WHERE (" + visible.sql() + ") AND id = ?",
                Long.class, params.toArray()) == 0) {
            boolean exists = jdbc.queryForObject("SELECT count(*) FROM pharmacy.transfer WHERE id = ?", Long.class,
                id) > 0;
            throw exists ? new HiddenTransferException() : new TransferNotFoundException();
        }
    }

    // --- reading

    private Header lock(long id, AhmsPrincipal who) {
        requireVisible(id, who);
        return jdbc.queryForObject("SELECT from_location_code, to_location_code, status, lock_version, transfer_no "
            + "FROM pharmacy.transfer WHERE id = ? FOR UPDATE",
            (rs, n) -> new Header(rs.getString(1), rs.getString(2), TransferStatus.valueOf(rs.getString(3)),
                rs.getLong(4), rs.getString(5)), id);
    }

    private static void require(Header header, long lockVersion, TransferStatus... allowed) {
        if (!List.of(allowed).contains(header.status())) {
            throw new TransferConflictException("not possible for a " + header.status() + " transfer");
        }
        if (header.lockVersion() != lockVersion) {
            throw new TransferConflictException("changed by someone else");
        }
    }

    private Map<Long, LineRow> lines(long transferId) {
        Map<Long, LineRow> lines = new LinkedHashMap<>();
        jdbc.query("SELECT l.id, l.item_id, i.base_unit_code, l.qty_requested FROM pharmacy.transfer_line l "
            + "JOIN pharmacy.item i ON i.id = l.item_id WHERE l.transfer_id = ? ORDER BY l.id", rs -> {
                lines.put(rs.getLong(1),
                    new LineRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getBigDecimal(4)));
            }, transferId);
        return lines;
    }

    /** The drawn lots, each with the cost it was issued at. */
    private Map<LotKey, Issued> issued(long transferId) {
        Map<LotKey, Issued> issued = new HashMap<>();
        // A lot retired since issue had a wrong expiry date (AHMS-268), so its goods arrive held. Quarantine, not
        // blocked: the receiving lot has the wrong date too, and a blocked lot can never be retired.
        jdbc.query("SELECT d.transfer_line_id, d.lot_id, d.item_id, d.qty_issued, l.lot_no, l.expiry_date, "
            + "CASE WHEN l.retired_at IS NULL THEN l.state ELSE 'QUARANTINE' END, "
            + "i.base_unit_code, s.unit_cost FROM pharmacy.transfer_line_lot d "
            + "JOIN pharmacy.transfer_line t ON t.id = d.transfer_line_id "
            + "JOIN pharmacy.lot l ON l.id = d.lot_id JOIN pharmacy.item i ON i.id = d.item_id "
            + "JOIN pharmacy.stock_ledger s ON s.posting_key = ? AND s.lot_id = d.lot_id "
            + "WHERE t.transfer_id = ?", rs -> {
                issued.put(new LotKey(rs.getLong(1), rs.getLong(2)),
                    new Issued(rs.getLong(3), rs.getBigDecimal(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class), LotState.valueOf(rs.getString(7)), rs.getString(8),
                        rs.getBigDecimal(9)));
            }, issueKey(transferId), transferId);
        return issued;
    }

    private TransferView view(long id) {
        Map<Long, List<TransferView.Lot>> lots = new HashMap<>();
        jdbc.query("SELECT d.transfer_line_id, d.lot_id, l.lot_no, l.expiry_date, d.qty_issued, d.qty_received, "
            + "d.qty_damaged FROM pharmacy.transfer_line_lot d "
            + "JOIN pharmacy.transfer_line t ON t.id = d.transfer_line_id JOIN pharmacy.lot l ON l.id = d.lot_id "
            + "WHERE t.transfer_id = ? ORDER BY l.expiry_date, d.lot_id", rs -> {
                BigDecimal issued = rs.getBigDecimal(5);
                BigDecimal received = rs.getBigDecimal(6);
                lots.computeIfAbsent(rs.getLong(1), line -> new ArrayList<>()).add(new TransferView.Lot(
                    rs.getLong(2), rs.getString(3), rs.getObject(4, LocalDate.class), issued, received,
                    rs.getBigDecimal(7), received == null ? null : issued.subtract(received)));
            }, id);
        List<TransferView.Line> lines = jdbc.query("SELECT l.id, l.item_id, i.name_en, i.base_unit_code, "
            + "l.qty_requested FROM pharmacy.transfer_line l JOIN pharmacy.item i ON i.id = l.item_id "
            + "WHERE l.transfer_id = ? ORDER BY l.id",
            (rs, n) -> new TransferView.Line(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                rs.getBigDecimal(5), lots.getOrDefault(rs.getLong(1), List.of())), id);
        return jdbc.queryForObject("SELECT transfer_no, from_location_code, to_location_code, status, "
            + "reject_reason, requested_at, issued_at, received_at, lock_version FROM pharmacy.transfer "
            + "WHERE id = ?",
            (rs, n) -> new TransferView(id, rs.getString(1), rs.getString(2), rs.getString(3),
                TransferStatus.valueOf(rs.getString(4)), rs.getString(5), instant(rs.getTimestamp(6)),
                instant(rs.getTimestamp(7)), instant(rs.getTimestamp(8)), rs.getLong(9), lines), id);
    }

    /**
     * The sender's lot number, unless the receiver has that number with another expiry, or usable while these goods are
     * held: then the goods get a lot of their own, numbered with the transfer.
     */
    private String arrivalLotNo(Header header, Issued lot, long senderLotId) {
        boolean clashes = jdbc.queryForObject("SELECT count(*) FROM pharmacy.lot WHERE item_id = ? "
            + "AND location_code = ? AND lower(lot_no) = lower(?) AND retired_at IS NULL "
            + "AND (expiry_date <> ? OR (state = 'AVAILABLE' AND ? <> 'AVAILABLE'))", Integer.class,
            lot.itemId(), header.to(), lot.lotNo(), lot.expiry(), lot.state().name()) > 0;
        if (!clashes) {
            return lot.lotNo();
        }
        String suffix = "/" + header.transferNo();
        if (lot.lotNo().length() + suffix.length() <= LOT_NO_MAX) {
            return lot.lotNo() + suffix;
        }
        // Cut to fit, keeping the sender's lot id so two long numbers cannot end up as one.
        suffix = "/" + senderLotId + suffix;
        return lot.lotNo().substring(0, LOT_NO_MAX - suffix.length()) + suffix;
    }

    // --- input

    /** The requested quantity of each item in its base unit. */
    private Map<Long, BigDecimal> wanted(List<TransferRequests.Wanted> lines) {
        Map<Long, BigDecimal> wanted = new LinkedHashMap<>();
        for (TransferRequests.Wanted line : lines) {
            if (jdbc.queryForObject("SELECT count(*) FROM pharmacy.item WHERE id = ? AND active", Integer.class,
                    line.itemId()) == 0 || wanted.containsKey(line.itemId())) {
                throw invalid("lines.itemId", "Invalid");
            }
            BigDecimal qty = base(line.itemId(), line.qty(), line.unitCode(), "lines", "qty");
            if (qty.signum() == 0) {
                throw invalid("lines.qty", "Min");
            }
            wanted.put(line.itemId(), qty);
        }
        return wanted;
    }

    /** Zero or more, converted exactly to the item's base unit. */
    private BigDecimal base(long itemId, BigDecimal qty, String unitCode, String list, String field) {
        BigDecimal factor = jdbc.queryForList("SELECT factor_to_base FROM pharmacy.item_unit_conversion "
            + "WHERE item_id = ? AND unit_code = ?", BigDecimal.class, itemId, unitCode)
            .stream().findFirst().orElseThrow(() -> invalid(list + ".unitCode", "Invalid"));
        if (qty.signum() < 0) {
            throw invalid(list + "." + field, "Min");
        }
        return StockMath.toBase(qty, factor).orElseThrow(() -> invalid(list + "." + field, "Digits"));
    }

    private TransferView sameRequest(long id, TransferRequests.Create body, Map<Long, BigDecimal> wanted,
                                     AhmsPrincipal who) {
        TransferView earlier = view(id);
        String requestedBy = jdbc.queryForObject("SELECT requested_by FROM pharmacy.transfer WHERE id = ?",
            String.class, id);
        boolean same = who.userId().equals(requestedBy) && earlier.fromLocation().equals(body.fromLocation())
            && earlier.lines().size() == wanted.size() && earlier.lines().stream().allMatch(line ->
                wanted.containsKey(line.itemId()) && wanted.get(line.itemId()).compareTo(line.qtyRequested()) == 0);
        if (!same) {
            throw new TransferConflictException("the request key was used for another request");
        }
        return earlier;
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

    private static String issueKey(long id) {
        return "transfer-" + id + "-issue";
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    private record Header(String from, String to, TransferStatus status, long lockVersion, String transferNo) {
    }

    private record LineRow(long id, long itemId, String baseUnit, BigDecimal requested) {
    }

    private record Drawn(long lineId, long itemId, long lotId, BigDecimal qty) {
    }

    private record LotKey(long lineId, long lotId) {
    }

    private record Issued(long itemId, BigDecimal qty, String lotNo, LocalDate expiry, LotState state,
                          String baseUnit, BigDecimal unitCost) {
    }
}
