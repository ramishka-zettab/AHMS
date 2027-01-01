package com.zettab.ahms.treatment;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.billing.price.PriceCategory;
import com.zettab.ahms.billing.price.PriceItemView;
import com.zettab.ahms.billing.price.PriceListService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The packages the hospital sells (AHMS-53). A package names its item of the price list and holds no amount. It is
 * never deleted, because sold packages point at it; a change reaches later sales only.
 */
@Service
public class PackageService {

    private static final String SELECT = "SELECT id, name_en, name_si, name_ta, days, sessions, price_item_id, active, "
        + "lock_version FROM treatment.package_def ";

    private final JdbcTemplate jdbc;
    private final PriceListService prices;
    private final AuditService audit;

    PackageService(JdbcTemplate jdbc, PriceListService prices, AuditService audit) {
        this.jdbc = jdbc;
        this.prices = prices;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<PackageView> list() {
        return query("ORDER BY lower(name_en)");
    }

    /** What can be sold now: the packages in use. */
    @Transactional(readOnly = true)
    public List<PackageView> onSale() {
        return query("WHERE active ORDER BY lower(name_en)");
    }

    @Transactional
    public PackageView create(PackageRequest request, String userId, String ip) {
        refuseIf(problems(request));
        long id;
        try {
            id = jdbc.queryForObject("INSERT INTO treatment.package_def (name_en, name_si, name_ta, days, sessions, "
                    + "price_item_id, active) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id", Long.class, request.nameEn(),
                blankToNull(request.nameSi()), blankToNull(request.nameTa()), request.days(), request.sessions(),
                request.priceItemId(), request.active() == null || request.active());
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        record("PACKAGE_CREATED", userId, ip, id);
        return find(id);
    }

    @Transactional
    public PackageView change(long id, PackageRequest request, String userId, String ip) {
        PackageView before = find(id);
        List<FieldIssue> issues = problems(request);
        if (request.lockVersion() == null) {
            issues.add(FieldIssue.of("lockVersion", "NotNull"));
        }
        refuseIf(issues);
        int rows;
        try {
            rows = jdbc.update("UPDATE treatment.package_def SET name_en = ?, name_si = ?, name_ta = ?, days = ?, "
                    + "sessions = ?, price_item_id = ?, active = ?, lock_version = lock_version + 1 "
                    + "WHERE id = ? AND lock_version = ?", request.nameEn(), blankToNull(request.nameSi()),
                blankToNull(request.nameTa()), request.days(), request.sessions(), request.priceItemId(),
                request.active() == null ? before.active() : request.active(), id, request.lockVersion());
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        if (rows == 0) {
            throw new PackageConflictException("The package was changed by someone else");
        }
        record("PACKAGE_CHANGED", userId, ip, id);
        return find(id);
    }

    private List<FieldIssue> problems(PackageRequest request) {
        List<FieldIssue> issues = new ArrayList<>();
        boolean priced = prices.items().stream().anyMatch(item -> item.id() == request.priceItemId()
            && item.category() == PriceCategory.PACKAGE);
        if (!priced) {
            issues.add(FieldIssue.of("priceItemId", "Unknown"));
        }
        return issues;
    }

    private PackageView find(long id) {
        return query("WHERE id = ?", id).stream().findFirst().orElseThrow(PackageNotFoundException::new);
    }

    private List<PackageView> query(String rest, Object... args) {
        Map<Long, BigDecimal> today = new HashMap<>();
        for (PriceItemView item : prices.items()) {
            today.put(item.id(), item.price());
        }
        return jdbc.query(SELECT + rest, (rs, row) -> new PackageView(rs.getLong("id"), rs.getString("name_en"),
            rs.getString("name_si"), rs.getString("name_ta"), rs.getInt("days"), rs.getInt("sessions"),
            rs.getLong("price_item_id"), today.get(rs.getLong("price_item_id")), rs.getBoolean("active"),
            rs.getLong("lock_version")), args);
    }

    private void record(String action, String userId, String ip, long id) {
        audit.record(new AuditEvent(userId, null, ip, action, "package", String.valueOf(id), null, null, Map.of()));
    }

    private static PackageConflictException nameTaken() {
        return new PackageConflictException("A package with this name already exists");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static void refuseIf(List<FieldIssue> issues) {
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
    }
}
