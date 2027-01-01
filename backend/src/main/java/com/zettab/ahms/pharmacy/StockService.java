package com.zettab.ahms.pharmacy;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.pharmacy.StockRefusedException.Reason;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one way stock changes (domain rules 4 and 5): see docs/modules/M05-stock.md.
 *
 * <p>There is no endpoint and no signed-in user here: <strong>the caller checks the permission and the store
 * scope</strong> ({@code DataScope.requireStore}) before calling. Writes join the caller's transaction, so stock
 * moves or does not move together with the action that caused it.
 *
 * <p>Locks are taken in one order (cost rows by item and location, then lots by id), so postings cannot deadlock each
 * other. Send all the movements of one document in one {@link #post} call to keep that true.
 */
@Service
public class StockService {

    private static final int KEY_MAX = 100;
    private static final int REF_TYPE_MAX = 50;
    private static final int TEXT_MAX = 100;
    private static final int LOT_NO_MAX = 60;
    private static final int REASON_MAX = 500;
    /** Reversal entries use keys that start with this, so post refuses it: the two can never clash. */
    private static final String REVERSAL_KEY_PREFIX = "reversal-of-";
    private static final String LEDGER_COLUMNS = "id, lot_id, movement_type, qty, unit_cost, ref_type, ref_id, "
        + "reverses_id";
    private static final String LEDGER_COLUMNS_OF_S = "s." + LEDGER_COLUMNS.replace(", ", ", s.");

    private static final String LOT_COLUMNS = "id, expiry_date, state, retired_at IS NOT NULL AS retired";

    private static final RowMapper<Entry> ENTRY = StockService::entry;

    private final JdbcTemplate jdbc;
    private final SettingsService settings;
    private final AuditService audit;
    private final Clock clock;

    StockService(JdbcTemplate jdbc, SettingsService settings, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Writes all the movements or none. The same key with the same lines returns what was written the first time.
     * A lot that is not the earliest to expire is accepted: {@link #pick} only suggests. A retired lot takes nothing.
     *
     * @return one entry per line, in the order of the lines
     * @throws InvalidInputException when the posting is incomplete or names an unknown item, location, lot or unit, or
     *                               a quantity or cost cannot be stored exactly
     * @throws StockRefusedException when the state of the stock does not allow it; see its reason
     */
    @Transactional
    public List<PostedMovement> post(StockPosting posting) {
        validate(posting);
        List<StockLine> lines = posting.lines();
        List<Place> places = places(lines);

        Map<Place, BigDecimal> averages = new TreeMap<>(Place.ORDER);
        for (Place place : new TreeSet<>(places)) {
            averages.put(place, lockCost(place));
        }
        lockLots(lines);

        List<PostedMovement> earlier = alreadyPosted(posting);
        if (earlier != null) {
            return earlier;
        }

        // Read only now, in statements of their own: they see what a posting we waited for has committed.
        Map<Place, BigDecimal> totals = new HashMap<>();
        averages.keySet().forEach(place -> totals.put(place, onHandAt(place)));
        Instant eventAt = posting.eventAt() == null ? clock.instant() : posting.eventAt();
        LocalDate day = LocalDate.ofInstant(eventAt, NumberSequenceService.HOSPITAL_ZONE);

        List<PostedMovement> posted = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            StockLine line = lines.get(i);
            Place place = places.get(i);
            BigDecimal factor = factor(place.itemId(), line.unitCode(), "lines[" + i + "].unitCode");
            BigDecimal qty = StockMath.toBase(line.qty(), factor).orElseThrow(invalid(i, "qty", "Digits"));
            BigDecimal given = line.unitCost() == null ? null
                : StockMath.costPerBase(line.unitCost(), factor).orElseThrow(invalid(i, "unitCost", "Digits"));

            Lot lot = line.lotId() != null ? lot(line.lotId()) : intoLot(line.newLot(), given, posting);
            if (lot.retired()) {
                throw new StockRefusedException(Reason.NOT_AVAILABLE);
            }
            if (qty.signum() < 0 && line.type().usableWhenTaken()) {
                requireUsable(lot, day);
            }
            BigDecimal onHand = onHand(lot.id()).add(qty);
            if (onHand.signum() < 0) {
                throw new StockRefusedException(Reason.INSUFFICIENT);
            }
            if (StockMath.toBase(onHand, BigDecimal.ONE).isEmpty()) {
                throw invalid(i, "qty", "Digits").get();
            }

            BigDecimal average = averages.get(place);
            BigDecimal cost = average;
            if (line.type().takesCost()) {
                cost = given;
                // Valued at the cost the entry stores, so a later recalculation gets the same average.
                BigDecimal value = given == null ? null : qty.multiply(given);
                averages.put(place, StockMath.average(totals.get(place), average, qty, value));
            }
            totals.merge(place, qty, BigDecimal::add);
            posted.add(insert(posting, i + 1, lot.id(), line.type(), qty, cost, eventAt));
        }
        averages.forEach(this::storeAverage);
        return List.copyOf(posted);
    }

    /**
     * Holds the lots until the caller's transaction ends, so nothing moves between a check the caller makes and what
     * it posts. Locks in the same order as {@link #post}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdLots(Collection<Long> lotIds) {
        Set<Place> places = new TreeSet<>();
        lotIds.forEach(id -> placeOfLot(id).ifPresent(places::add));
        places.forEach(this::lockCost);
        lotIds.stream().sorted().forEach(this::lockLot);
    }

    /**
     * Which lots to take for a quantity, earliest expiry first. Expired, held and empty lots are never suggested.
     * Takes no lock: {@link #post} checks again, and a caller that loses a race picks again, in a new transaction
     * (a refusal marks the one it happened in for rollback).
     */
    @Transactional(readOnly = true)
    public Pick pick(long itemId, String locationCode, BigDecimal qty, String unitCode) {
        String base = jdbc.queryForList("SELECT base_unit_code FROM pharmacy.item WHERE id = ?", String.class, itemId)
            .stream().findFirst().orElseThrow(() -> invalid("itemId", "Unknown"));
        BigDecimal wanted = qty == null || qty.signum() <= 0 ? null
            : StockMath.toBase(qty, factor(itemId, unitCode, "unitCode")).orElse(null);
        if (wanted == null) {
            throw invalid("qty", "Invalid");
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), NumberSequenceService.HOSPITAL_ZONE);
        // Not set means every lot is flagged: warning too often is safer than not at all.
        Optional<Integer> warningDays = settings.integer(SettingKeys.LIMITS_EXPIRY_WARNING);
        LocalDate warnUpTo = warningDays.map(today::plusDays).orElse(LocalDate.MAX);

        List<PickedLot> lots = new ArrayList<>();
        BigDecimal left = wanted;
        for (PickedLot usable : jdbc.query(
                "SELECT l.id, l.lot_no, l.expiry_date, b.on_hand FROM pharmacy.lot l "
                    + "JOIN pharmacy.stock_balance b ON b.lot_id = l.id WHERE l.item_id = ? AND l.location_code = ? "
                    + "AND l.state = 'AVAILABLE' AND l.expiry_date >= ? AND b.on_hand > 0 "
                    + "ORDER BY l.expiry_date, l.id",
                (rs, n) -> {
                    LocalDate expiry = rs.getObject("expiry_date", LocalDate.class);
                    return new PickedLot(rs.getLong("id"), rs.getString("lot_no"), expiry,
                        rs.getBigDecimal("on_hand"), !expiry.isAfter(warnUpTo));
                },
                itemId, locationCode, today)) {
            if (left.signum() == 0) {
                break;
            }
            BigDecimal take = usable.qty().min(left);
            lots.add(new PickedLot(usable.lotId(), usable.lotNo(), usable.expiryDate(), take, usable.nearExpiry()));
            left = left.subtract(take);
        }
        return new Pick(lots, base, left);
    }

    /**
     * Corrects entries, each with an opposite one linked to it at the same cost. Nothing is changed or deleted. It
     * works on an expired or held lot. Reversing an entry again returns its reversal. Pass all the entries of a
     * document in one call, so locks are taken in the same order as {@link #post} takes them.
     *
     * @return one reversal per entry, in the order given, which is also the order they are applied in
     * @throws InvalidInputException when no entry or an unknown one is given, a text is blank or too long, or the
     *                               stock would not fit
     * @throws StockRefusedException when an entry is itself a reversal, or the stock is no longer there to take back
     */
    @Transactional
    public List<PostedMovement> reverse(List<Long> ledgerIds, String refType, String refId, String userId) {
        List<FieldIssue> issues = new ArrayList<>();
        if (ledgerIds == null || ledgerIds.isEmpty() || ledgerIds.stream().anyMatch(Objects::isNull)) {
            issues.add(FieldIssue.of("ledgerId", "NotEmpty"));
        }
        requireText(issues, "refType", refType, REF_TYPE_MAX);
        requireText(issues, "refId", refId, TEXT_MAX);
        requireText(issues, "userId", userId, TEXT_MAX);
        throwIfAny(issues);

        List<Entry> originals = ledgerIds.stream().map(this::reversible).toList();
        Map<Long, Place> places = new HashMap<>();
        originals.forEach(o -> places.put(o.lotId(), placeOfLot(o.lotId()).orElseThrow()));
        new TreeSet<>(places.values()).forEach(this::lockCost);
        places.keySet().stream().sorted().forEach(this::lockLot);

        List<PostedMovement> reversals = new ArrayList<>();
        Map<Long, Long> written = new LinkedHashMap<>();
        Set<Place> corrected = new LinkedHashSet<>();
        for (Entry original : originals) {
            Optional<Entry> already = jdbc.query("SELECT " + LEDGER_COLUMNS
                + " FROM pharmacy.stock_ledger WHERE reverses_id = ?", ENTRY, original.id()).stream().findFirst();
            if (already.isPresent()) {
                reversals.add(already.get().posted());
                continue;
            }
            Entry reversal = undo(original, refType, refId, userId);
            written.put(original.id(), reversal.id());
            corrected.add(places.get(original.lotId()));
            reversals.add(reversal.posted());
        }
        corrected.forEach(place -> storeAverage(place, averageWithoutReversed(place)));
        // Last, because the audit log takes a lock of its own that is held until the transaction ends.
        written.forEach((original, reversal) -> audit.record(new AuditEvent(userId, null, null,
            "STOCK_MOVEMENT_REVERSED", "stock_ledger", String.valueOf(original), null, null,
            Map.of("reversalId", String.valueOf(reversal)))));
        return List.copyOf(reversals);
    }

    /**
     * Takes a lot out of use for good, so its number can be received again: the correction for a wrong expiry date,
     * after reversing what was posted to it. Nothing posted to the lot changes. Retiring it again does nothing.
     *
     * @param reason why, kept on the lot; no patient or other personal details
     * @throws InvalidInputException when the lot is unknown, or a text is blank or too long
     * @throws StockRefusedException when a movement of the lot is not reversed, or it is blocked or rejected
     */
    @Transactional
    public void retireLot(long lotId, String reason, String userId) {
        List<FieldIssue> issues = new ArrayList<>();
        requireText(issues, "reason", reason, REASON_MAX);
        requireText(issues, "userId", userId, TEXT_MAX);
        throwIfAny(issues);

        lockCost(placeOfLot(lotId).orElseThrow(() -> invalid("lotId", "Unknown")));
        lockLot(lotId);
        Lot lot = lot(lotId);
        if (lot.retired()) {
            return;
        }
        if (lot.state() == LotState.BLOCKED || lot.state() == LotState.REJECTED) {
            throw new StockRefusedException(Reason.NOT_AVAILABLE);
        }
        if (exists("SELECT count(*) FROM pharmacy.stock_ledger s WHERE s.lot_id = ? AND s.reverses_id IS NULL "
                + "AND NOT EXISTS (SELECT 1 FROM pharmacy.stock_ledger r WHERE r.reverses_id = s.id)", lotId)) {
            throw new StockRefusedException(Reason.LOT_IN_USE);
        }
        jdbc.update("UPDATE pharmacy.lot SET retired_at = ?, retired_by = ?, retire_reason = ? WHERE id = ?",
            Timestamp.from(clock.instant()), userId, reason, lotId);
        // The reason stays on the lot: audit details hold references only.
        audit.record(new AuditEvent(userId, null, null, "STOCK_LOT_RETIRED", "lot", String.valueOf(lotId), null, null,
            null));
    }

    private Entry reversible(long ledgerId) {
        Entry entry = jdbc.query("SELECT " + LEDGER_COLUMNS + " FROM pharmacy.stock_ledger WHERE id = ?", ENTRY,
            ledgerId).stream().findFirst().orElseThrow(() -> invalid("ledgerId", "Unknown"));
        if (entry.reversesId() != null) {
            throw new StockRefusedException(Reason.NOT_REVERSIBLE);
        }
        return entry;
    }

    private Entry undo(Entry original, String refType, String refId, String userId) {
        BigDecimal qty = original.qty().negate();
        BigDecimal onHand = onHand(original.lotId()).add(qty);
        if (onHand.signum() < 0) {
            throw new StockRefusedException(Reason.INSUFFICIENT);
        }
        if (StockMath.toBase(onHand, BigDecimal.ONE).isEmpty()) {
            throw invalid("ledgerId", "Digits");
        }
        return jdbc.queryForObject("INSERT INTO pharmacy.stock_ledger (lot_id, movement_type, qty, unit_cost, "
            + "ref_type, ref_id, reverses_id, user_id, event_at, posting_key, line_no) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1) RETURNING " + LEDGER_COLUMNS, ENTRY,
            original.lotId(), original.type().name(), qty, original.unitCost(), refType, refId, original.id(), userId,
            Timestamp.from(clock.instant()), REVERSAL_KEY_PREFIX + original.id());
    }

    /**
     * The average as it would be had the reversed entries never been posted: the standing entries of the item at the
     * location, replayed in the order they were written. Null when no standing receipt has a cost.
     */
    private BigDecimal averageWithoutReversed(Place place) {
        // May be negative part way, where stock of a reversed receipt was used. It is what is really there again
        // once later entries are counted, so only the weight given to it is floored.
        BigDecimal onHand = BigDecimal.ZERO;
        BigDecimal average = null;
        for (Entry entry : jdbc.query("SELECT " + LEDGER_COLUMNS_OF_S + " FROM pharmacy.stock_ledger s "
                + "JOIN pharmacy.lot l ON l.id = s.lot_id WHERE l.item_id = ? AND l.location_code = ? "
                + "AND s.reverses_id IS NULL "
                + "AND NOT EXISTS (SELECT 1 FROM pharmacy.stock_ledger r WHERE r.reverses_id = s.id) ORDER BY s.id",
                ENTRY, place.itemId(), place.locationCode())) {
            if (entry.type().takesCost() && entry.unitCost() != null) {
                average = StockMath.average(onHand.max(BigDecimal.ZERO), average, entry.qty(),
                    entry.qty().multiply(entry.unitCost()));
            }
            onHand = onHand.add(entry.qty());
        }
        return average;
    }

    // --- locking and reading

    /** Locks the item at the location, creating its cost row the first time, and returns the average. */
    private BigDecimal lockCost(Place place) {
        jdbc.update("INSERT INTO pharmacy.stock_cost (item_id, location_code) VALUES (?, ?) ON CONFLICT DO NOTHING",
            place.itemId(), place.locationCode());
        return jdbc.query("SELECT average_cost FROM pharmacy.stock_cost WHERE item_id = ? AND location_code = ? "
            + "FOR UPDATE", (rs, n) -> rs.getBigDecimal(1), place.itemId(), place.locationCode()).get(0);
    }

    private void storeAverage(Place place, BigDecimal average) {
        jdbc.update("UPDATE pharmacy.stock_cost SET average_cost = ? WHERE item_id = ? AND location_code = ?",
            average, place.itemId(), place.locationCode());
    }

    /** Locks the lots that already exist, by id, so a lot cannot be blocked while it is being taken. */
    private void lockLots(List<StockLine> lines) {
        lines.stream()
            .map(line -> line.lotId() != null ? line.lotId() : findLot(line.newLot()).map(Lot::id).orElse(null))
            .filter(Objects::nonNull)
            .sorted()
            .distinct()
            .forEach(this::lockLot);
    }

    private void lockLot(long lotId) {
        jdbc.queryForList("SELECT id FROM pharmacy.lot WHERE id = ? FOR NO KEY UPDATE", Long.class, lotId);
    }

    private Optional<Place> placeOfLot(long lotId) {
        return jdbc.query("SELECT item_id, location_code FROM pharmacy.lot WHERE id = ?",
            (rs, n) -> new Place(rs.getLong(1), rs.getString(2)), lotId).stream().findFirst();
    }

    /** Where each line moves stock. Both never change for a lot, so they can be read before locking. */
    private List<Place> places(List<StockLine> lines) {
        List<Place> places = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            StockLine line = lines.get(i);
            if (line.lotId() != null) {
                places.add(placeOfLot(line.lotId()).orElseThrow(invalid(i, "lotId", "Unknown")));
                continue;
            }
            NewLot lot = line.newLot();
            if (!exists("SELECT count(*) FROM pharmacy.item WHERE id = ?", lot.itemId())) {
                throw invalid(i, "lot.itemId", "Unknown").get();
            }
            if (!exists("SELECT count(*) FROM pharmacy.stock_location WHERE code = ?", lot.locationCode())) {
                throw invalid(i, "lot.locationCode", "Unknown").get();
            }
            places.add(new Place(lot.itemId(), lot.locationCode()));
        }
        return places;
    }

    private boolean exists(String countSql, Object value) {
        return jdbc.queryForObject(countSql, Integer.class, value) > 0;
    }

    private Lot lot(long lotId) {
        return jdbc.queryForObject("SELECT " + LOT_COLUMNS + " FROM pharmacy.lot WHERE id = ?", StockService::lot,
            lotId);
    }

    private Optional<Lot> findLot(NewLot lot) {
        return jdbc.query("SELECT " + LOT_COLUMNS + " FROM pharmacy.lot WHERE item_id = ? AND location_code = ? "
            + "AND lower(lot_no) = lower(?) AND retired_at IS NULL", StockService::lot, lot.itemId(),
            lot.locationCode(), lot.lotNo()).stream().findFirst();
    }

    /** The lot incoming goods join, created when the location does not have it yet. */
    private Lot intoLot(NewLot wanted, BigDecimal unitCost, StockPosting posting) {
        Optional<Lot> found = findLot(wanted);
        if (found.isEmpty()) {
            long id = jdbc.queryForObject("INSERT INTO pharmacy.lot (item_id, location_code, lot_no, expiry_date, "
                + "state, unit_cost, source_type, source_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
                Long.class, wanted.itemId(), wanted.locationCode(), wanted.lotNo(), wanted.expiryDate(),
                wanted.state().name(), unitCost, posting.refType(), posting.refId());
            return new Lot(id, wanted.expiryDate(), wanted.state(), false);
        }
        Lot lot = found.get();
        boolean releasesUncheckedGoods = lot.state() == LotState.AVAILABLE && wanted.state() != LotState.AVAILABLE;
        if (!lot.expiry().equals(wanted.expiryDate()) || releasesUncheckedGoods) {
            throw new StockRefusedException(Reason.LOT_MISMATCH);
        }
        return lot;
    }

    private static void requireUsable(Lot lot, LocalDate day) {
        if (lot.state() != LotState.AVAILABLE) {
            throw new StockRefusedException(Reason.NOT_AVAILABLE);
        }
        if (lot.expiry().isBefore(day)) {
            throw new StockRefusedException(Reason.EXPIRED);
        }
    }

    private BigDecimal onHand(long lotId) {
        return jdbc.queryForObject("SELECT on_hand FROM pharmacy.stock_balance WHERE lot_id = ?", BigDecimal.class,
            lotId);
    }

    /** Everything the location owns of the item, held and expired stock included. */
    private BigDecimal onHandAt(Place place) {
        return jdbc.queryForObject("SELECT coalesce(sum(b.on_hand), 0) FROM pharmacy.lot l "
            + "JOIN pharmacy.stock_balance b ON b.lot_id = l.id WHERE l.item_id = ? AND l.location_code = ?",
            BigDecimal.class, place.itemId(), place.locationCode());
    }

    private BigDecimal factor(long itemId, String unitCode, String field) {
        return jdbc.queryForList("SELECT factor_to_base FROM pharmacy.item_unit_conversion WHERE item_id = ? "
            + "AND unit_code = ?", BigDecimal.class, itemId, unitCode)
            .stream().findFirst().orElseThrow(() -> invalid(field, "Unknown"));
    }

    // --- writing

    private PostedMovement insert(StockPosting posting, int lineNo, long lotId, MovementType type, BigDecimal qty,
                                  BigDecimal unitCost, Instant eventAt) {
        try {
            return jdbc.queryForObject("INSERT INTO pharmacy.stock_ledger (lot_id, movement_type, qty, unit_cost, "
                + "ref_type, ref_id, user_id, event_at, posting_key, line_no) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "RETURNING " + LEDGER_COLUMNS, ENTRY,
                lotId, type.name(), qty, unitCost, posting.refType(), posting.refId(), posting.userId(),
                Timestamp.from(eventAt), posting.idempotencyKey(), lineNo).posted();
        } catch (DuplicateKeyException e) {
            // Another posting took the key while this one ran: they share no item, so they are not the same.
            throw new StockRefusedException(Reason.KEY_REUSED);
        }
    }

    /**
     * The entries written under this key before, or null when there are none.
     *
     * @throws StockRefusedException when they are not what these lines ask for
     */
    private List<PostedMovement> alreadyPosted(StockPosting posting) {
        List<Entry> stored = jdbc.query("SELECT " + LEDGER_COLUMNS
            + " FROM pharmacy.stock_ledger WHERE posting_key = ? ORDER BY line_no", ENTRY, posting.idempotencyKey());
        if (stored.isEmpty()) {
            return null;
        }
        if (stored.size() != posting.lines().size()) {
            throw new StockRefusedException(Reason.KEY_REUSED);
        }
        for (int i = 0; i < stored.size(); i++) {
            if (!matches(stored.get(i), posting, posting.lines().get(i))) {
                throw new StockRefusedException(Reason.KEY_REUSED);
            }
        }
        return stored.stream().map(Entry::posted).toList();
    }

    private boolean matches(Entry stored, StockPosting posting, StockLine line) {
        if (line.lotId() != null ? line.lotId() != stored.lotId() : !isLot(stored.lotId(), line.newLot())) {
            return false;
        }
        long lotId = stored.lotId();
        if (line.type() != stored.type()
                || !posting.refType().equals(stored.refType()) || !posting.refId().equals(stored.refId())) {
            return false;
        }
        BigDecimal factor = factor(placeOfLot(lotId).orElseThrow().itemId(), line.unitCode(), "unitCode");
        boolean sameQty = StockMath.toBase(line.qty(), factor)
            .filter(qty -> qty.compareTo(stored.qty()) == 0).isPresent();
        if (!sameQty || !line.type().takesCost()) {
            return sameQty;
        }
        BigDecimal cost = line.unitCost() == null ? null
            : StockMath.costPerBase(line.unitCost(), factor).orElse(null);
        return cost == null ? line.unitCost() == null && stored.unitCost() == null
            : stored.unitCost() != null && cost.compareTo(stored.unitCost()) == 0;
    }

    /**
     * Whether the lot is the one named. It is checked against the stored lot, not looked up by number, because the lot
     * may have been retired and its number received again. The expiry never changes, so another one is another request.
     */
    private boolean isLot(long lotId, NewLot named) {
        return jdbc.queryForObject("SELECT count(*) FROM pharmacy.lot WHERE id = ? AND item_id = ? "
            + "AND location_code = ? AND lower(lot_no) = lower(?) AND expiry_date = ?", Integer.class, lotId,
            named.itemId(), named.locationCode(), named.lotNo(), named.expiryDate()) == 1;
    }

    // --- input

    private static void validate(StockPosting posting) {
        Objects.requireNonNull(posting, "posting");
        List<FieldIssue> issues = new ArrayList<>();
        requireText(issues, "idempotencyKey", posting.idempotencyKey(), KEY_MAX);
        if (posting.idempotencyKey() != null && posting.idempotencyKey().startsWith(REVERSAL_KEY_PREFIX)) {
            issues.add(FieldIssue.of("idempotencyKey", "Invalid"));
        }
        requireText(issues, "refType", posting.refType(), REF_TYPE_MAX);
        requireText(issues, "refId", posting.refId(), TEXT_MAX);
        requireText(issues, "userId", posting.userId(), TEXT_MAX);
        if (posting.lines() == null || posting.lines().isEmpty()) {
            issues.add(FieldIssue.of("lines", "NotEmpty"));
        } else {
            for (int i = 0; i < posting.lines().size(); i++) {
                validate(issues, "lines[" + i + "].", posting.lines().get(i));
            }
        }
        throwIfAny(issues);
    }

    private static void validate(List<FieldIssue> issues, String at, StockLine line) {
        if (line == null || line.type() == null) {
            issues.add(FieldIssue.of(at + "type", "NotNull"));
            return;
        }
        if (line.qty() == null || !line.type().allows(line.qty().signum())) {
            issues.add(FieldIssue.of(at + "qty", "Invalid"));
        }
        requireText(issues, at + "unitCode", line.unitCode(), TEXT_MAX);
        if (line.unitCost() != null && (!line.type().takesCost() || line.unitCost().signum() < 0)) {
            issues.add(FieldIssue.of(at + "unitCost", "Invalid"));
        }
        if ((line.lotId() == null) == (line.newLot() == null)) {
            issues.add(FieldIssue.of(at + "lotId", "Invalid"));
        } else if (line.newLot() != null) {
            NewLot lot = line.newLot();
            // Only goods coming in can name a lot by number.
            if (line.qty() != null && line.qty().signum() < 0) {
                issues.add(FieldIssue.of(at + "lotId", "NotNull"));
            }
            requireText(issues, at + "lot.lotNo", lot.lotNo(), LOT_NO_MAX);
            requireText(issues, at + "lot.locationCode", lot.locationCode(), TEXT_MAX);
            if (lot.expiryDate() == null) {
                issues.add(FieldIssue.of(at + "lot.expiryDate", "NotNull"));
            }
            if (lot.state() == null) {
                issues.add(FieldIssue.of(at + "lot.state", "NotNull"));
            }
        }
    }

    private static void requireText(List<FieldIssue> issues, String field, String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            issues.add(FieldIssue.of(field, "Size"));
        }
    }

    private static void throwIfAny(List<FieldIssue> issues) {
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    private static java.util.function.Supplier<InvalidInputException> invalid(int line, String field, String code) {
        return () -> invalid("lines[" + line + "]." + field, code);
    }

    // --- rows

    private static Lot lot(ResultSet rs, int n) throws SQLException {
        return new Lot(rs.getLong("id"), rs.getObject("expiry_date", LocalDate.class),
            LotState.valueOf(rs.getString("state")), rs.getBoolean("retired"));
    }

    private static Entry entry(ResultSet rs, int n) throws SQLException {
        return new Entry(rs.getLong("id"), rs.getLong("lot_id"), MovementType.valueOf(rs.getString("movement_type")),
            rs.getBigDecimal("qty"), rs.getBigDecimal("unit_cost"), rs.getString("ref_type"), rs.getString("ref_id"),
            rs.getObject("reverses_id", Long.class));
    }

    private record Place(long itemId, String locationCode) implements Comparable<Place> {

        static final Comparator<Place> ORDER = Comparator.comparingLong(Place::itemId)
            .thenComparing(Place::locationCode);

        @Override
        public int compareTo(Place other) {
            return ORDER.compare(this, other);
        }
    }

    private record Lot(long id, LocalDate expiry, LotState state, boolean retired) {
    }

    private record Entry(long id, long lotId, MovementType type, BigDecimal qty, BigDecimal unitCost, String refType,
                         String refId, Long reversesId) {

        PostedMovement posted() {
            return new PostedMovement(id, lotId, type, qty, unitCost);
        }
    }
}
