package com.zettab.ahms.billing.price;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.billing.PriceLookup;
import com.zettab.ahms.identity.UserNameService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.money.Money;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The price list (AHMS-86). A price applies from a date and is never edited; a change larger than the
 * {@code limits.price_change_approval} setting waits until a second person approves it. Charges already made keep
 * their price, and no price may start before today.
 */
@Service
public class PriceListService implements PriceLookup {

    private static final String APPROVED = "APPROVED";
    private static final String PENDING = "PENDING";
    private static final String REJECTED = "REJECTED";
    /** The last year an ISO date is written with four digits. */
    private static final int LAST_YEAR = 9999;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    // The later decision wins when two approved prices start on the same day.
    private static final String ORDER = "effective_from DESC, coalesce(decided_at, proposed_at) DESC, id DESC";
    private static final String IN_FORCE = "SELECT amount FROM billing.price_version WHERE price_item_id = ? "
        + "AND status = 'APPROVED' AND effective_from <= ? ORDER BY " + ORDER + " LIMIT 1";
    private static final String VERSIONS = "SELECT v.id, v.amount, (SELECT p.amount FROM billing.price_version p "
        + "WHERE p.price_item_id = v.price_item_id AND p.status = 'APPROVED' AND p.id <> v.id "
        + "AND (p.effective_from, coalesce(p.decided_at, p.proposed_at), p.id) "
        + "< (v.effective_from, coalesce(v.decided_at, v.proposed_at), v.id) "
        + "ORDER BY p.effective_from DESC, coalesce(p.decided_at, p.proposed_at) DESC, p.id DESC LIMIT 1) "
        + "AS previous_amount, v.effective_from, v.reason, v.status, v.proposed_by, v.proposed_at, v.decided_by, "
        + "v.decided_at FROM billing.price_version v ";
    private static final RowMapper<PriceVersionView> VERSION = PriceListService::version;

    private final JdbcTemplate jdbc;
    private final SettingsService settings;
    private final AuditService audit;
    private final Clock clock;
    private final UserNameService users;

    PriceListService(JdbcTemplate jdbc, SettingsService settings, AuditService audit, Clock clock,
            UserNameService users) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Money> unitPrice(long priceItemId, LocalDate on) {
        return amountOn(priceItemId, on).map(Money::of);
    }

    @Transactional(readOnly = true)
    public List<PriceItemView> items() {
        LocalDate today = today();
        return jdbc.query("SELECT id, category, name_en, name_si, name_ta, (SELECT amount FROM billing.price_version "
                + "v WHERE v.price_item_id = i.id AND v.status = 'APPROVED' AND v.effective_from <= ? ORDER BY " + ORDER
                + " LIMIT 1) AS price FROM billing.price_item i ORDER BY category, lower(name_en)",
            (rs, row) -> new PriceItemView(rs.getLong("id"), PriceCategory.valueOf(rs.getString("category")),
                rs.getString("name_en"), rs.getString("name_si"), rs.getString("name_ta"), rs.getBigDecimal("price"),
                null),
            Date.valueOf(today)).stream().map(item -> withPending(item)).toList();
    }

    /** Every price an item has had or been proposed, latest start first. */
    @Transactional(readOnly = true)
    public List<PriceVersionView> history(long itemId) {
        requireItem(itemId, false);
        return named(jdbc.query(VERSIONS + "WHERE v.price_item_id = ? ORDER BY v.effective_from DESC, "
            + "coalesce(v.decided_at, v.proposed_at) DESC, v.id DESC", VERSION, itemId));
    }

    /** A new item. Its first price replaces nothing, so it needs no approval. */
    @Transactional
    public long create(PriceItemRequest request, String userId, String ip) {
        requireNotPast(request.price(), "price.effectiveFrom");
        long id;
        try {
            id = jdbc.queryForObject("INSERT INTO billing.price_item (category, name_en, name_si, name_ta, "
                    + "created_by) VALUES (?, ?, ?, ?, ?) RETURNING id", Long.class, request.category().name(),
                request.nameEn().strip(), blankToNull(request.nameSi()), blankToNull(request.nameTa()), userId);
        } catch (DuplicateKeyException e) {
            throw new PriceConflictException("An item with this name is already in the category");
        }
        long version = insert(id, request.price(), APPROVED, userId);
        record("PRICE_ITEM_CREATED", userId, ip, id, version);
        return id;
    }

    @Transactional
    public PriceVersionView propose(long itemId, PriceRequest request, String userId, String ip) {
        requireItem(itemId, true);
        requireNotPast(request, "effectiveFrom");
        if (pending(itemId).isPresent()) {
            throw new PriceConflictException("A change of this price is already waiting for approval");
        }
        // Against the price today and the one it would replace, so a scheduled price cannot be a stepping stone.
        Optional<BigDecimal> now = amountOn(itemId, today());
        Optional<BigDecimal> then = amountOn(itemId, request.effectiveFrom());
        // An item that has not started yet is compared with the price it is going to start at.
        boolean large = now.isEmpty() && then.isEmpty()
            ? isLarge(firstScheduled(itemId), request.amount())
            : isLarge(now, request.amount()) || isLarge(then, request.amount());
        long id = insert(itemId, request, large ? PENDING : APPROVED, userId);
        record(large ? "PRICE_PROPOSED" : "PRICE_CHANGED", userId, ip, itemId, id);
        return byId(id);
    }

    @Transactional
    public PriceVersionView approve(long versionId, String userId, String ip) {
        PriceVersionView waiting = waiting(versionId);
        if (waiting.proposedBy().equals(userId)) {
            throw new PriceConflictException("Whoever proposed a price cannot approve it");
        }
        if (waiting.effectiveFrom().isBefore(today())) {
            throw new PriceConflictException("The start date has passed: reject this and propose the price again");
        }
        return decide(versionId, APPROVED, "PRICE_APPROVED", userId, ip);
    }

    /** The proposer may reject their own, to withdraw it. */
    @Transactional
    public PriceVersionView reject(long versionId, String userId, String ip) {
        waiting(versionId);
        return decide(versionId, REJECTED, "PRICE_REJECTED", userId, ip);
    }

    private PriceVersionView decide(long versionId, String status, String action, String userId, String ip) {
        long item = jdbc.queryForObject("UPDATE billing.price_version SET status = ?, decided_by = ?, decided_at = ? "
            + "WHERE id = ? RETURNING price_item_id", Long.class, status, userId, Timestamp.from(clock.instant()),
            versionId);
        record(action, userId, ip, item, versionId);
        return byId(versionId);
    }

    /** The waiting price, locked so two people cannot decide it at once. */
    private PriceVersionView waiting(long versionId) {
        List<String> status = jdbc.queryForList(
            "SELECT status FROM billing.price_version WHERE id = ? FOR UPDATE", String.class, versionId);
        if (status.isEmpty()) {
            throw new PriceNotFoundException();
        }
        if (!PENDING.equals(status.getFirst())) {
            throw new PriceConflictException("This price is not waiting for approval");
        }
        return byId(versionId);
    }

    private boolean isLarge(Optional<BigDecimal> current, BigDecimal proposed) {
        if (current.isEmpty() || current.get().compareTo(proposed) == 0) {
            return false;
        }
        Optional<BigDecimal> limit = settings.decimal(SettingKeys.LIMITS_PRICE_CHANGE_APPROVAL);
        // With no limit set, or no price to take a percentage of, every change is approved by a second person.
        if (limit.isEmpty() || current.get().signum() == 0) {
            return true;
        }
        BigDecimal change = proposed.subtract(current.get()).abs().multiply(HUNDRED);
        return change.compareTo(limit.get().multiply(current.get())) > 0;
    }

    private Optional<BigDecimal> amountOn(long itemId, LocalDate on) {
        return jdbc.queryForList(IN_FORCE, BigDecimal.class, itemId, Date.valueOf(on)).stream().findFirst();
    }

    /** The price the item is going to start at: the earliest date, and on that date the later decision. */
    private Optional<BigDecimal> firstScheduled(long itemId) {
        return jdbc.queryForList("SELECT amount FROM billing.price_version WHERE price_item_id = ? "
            + "AND status = 'APPROVED' ORDER BY effective_from, coalesce(decided_at, proposed_at) DESC, id DESC LIMIT 1", BigDecimal.class, itemId)
            .stream().findFirst();
    }

    private long insert(long itemId, PriceRequest request, String status, String userId) {
        return jdbc.queryForObject("INSERT INTO billing.price_version (price_item_id, amount, effective_from, reason, "
                + "status, proposed_by, proposed_at) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id", Long.class, itemId,
            request.amount(), Date.valueOf(request.effectiveFrom()), request.reason().strip(), status, userId,
            Timestamp.from(clock.instant()));
    }

    /** With {@code lock}, changes to one item's price take turns. */
    private void requireItem(long itemId, boolean lock) {
        if (jdbc.queryForList("SELECT id FROM billing.price_item WHERE id = ?" + (lock ? " FOR UPDATE" : ""),
                Long.class, itemId).isEmpty()) {
            throw new PriceNotFoundException();
        }
    }

    private void requireNotPast(PriceRequest request, String field) {
        if (request.effectiveFrom().isBefore(today())) {
            throw new InvalidInputException(List.of(FieldIssue.of(field, "PastDate")));
        }
        if (request.effectiveFrom().getYear() > LAST_YEAR) {
            throw new InvalidInputException(List.of(FieldIssue.of(field, "Invalid")));
        }
    }

    private Optional<PriceVersionView> pending(long itemId) {
        return jdbc.query(VERSIONS + "WHERE v.price_item_id = ? AND v.status = 'PENDING'", VERSION, itemId)
            .stream().findFirst().map(version -> named(List.of(version)).getFirst());
    }

    /** Adds the display names, which the screen shows in place of user ids. */
    private List<PriceVersionView> named(List<PriceVersionView> versions) {
        Map<Long, String> names = users.names(versions.stream()
            .flatMap(v -> Stream.of(v.proposedBy(), v.decidedBy())).filter(PriceListService::isUserId).map(Long::valueOf)
            .distinct().toList());
        return versions.stream().map(v -> new PriceVersionView(v.id(), v.amount(), v.previousAmount(),
            v.effectiveFrom(), v.reason(), v.status(), v.proposedBy(), name(names, v.proposedBy()), v.proposedAt(),
            v.decidedBy(), name(names, v.decidedBy()), v.decidedAt())).toList();
    }

    private static String name(Map<Long, String> names, String userId) {
        return isUserId(userId) ? names.get(Long.valueOf(userId)) : null;
    }

    /** The columns are text: a row written outside the application must not break the list. */
    private static boolean isUserId(String userId) {
        return userId != null && userId.matches("\\d{1,18}");
    }

    private PriceItemView withPending(PriceItemView item) {
        return new PriceItemView(item.id(), item.category(), item.nameEn(), item.nameSi(), item.nameTa(),
            item.price(), pending(item.id()).orElse(null));
    }

    private PriceVersionView byId(long versionId) {
        return jdbc.queryForObject(VERSIONS + "WHERE v.id = ?", VERSION, versionId);
    }

    /** Ids only: audit rows can never be changed, and the price rows hold the amounts and the reason. */
    private void record(String action, String userId, String ip, long itemId, long versionId) {
        audit.record(new AuditEvent(userId, null, ip, action, "price_item", String.valueOf(itemId), null, null,
            Map.of("versionId", String.valueOf(versionId))));
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), NumberSequenceService.HOSPITAL_ZONE);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static PriceVersionView version(ResultSet rs, int row) throws SQLException {
        Timestamp decided = rs.getTimestamp("decided_at");
        Instant decidedAt = decided == null ? null : decided.toInstant();
        return new PriceVersionView(rs.getLong("id"), rs.getBigDecimal("amount"),
            rs.getBigDecimal("previous_amount"), rs.getDate("effective_from").toLocalDate(), rs.getString("reason"),
            rs.getString("status"), rs.getString("proposed_by"), null, rs.getTimestamp("proposed_at").toInstant(),
            rs.getString("decided_by"), null, decidedAt);
    }
}
