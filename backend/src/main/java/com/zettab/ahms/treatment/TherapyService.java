package com.zettab.ahms.treatment;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.billing.price.PriceCategory;
import com.zettab.ahms.billing.price.PriceItemView;
import com.zettab.ahms.billing.price.PriceListService;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The therapy catalogue (AHMS-48). A therapy names its item of the price list and holds no amount, so a new price
 * reaches new charges only. It is never deleted, because plans and sessions point at it; it is made inactive.
 */
@Service
public class TherapyService {

    private static final String ROOM_TYPES = "therapy_room_type";
    private static final String OILS = "therapy_oil";
    private static final BigDecimal MAX_TEMPERATURE_C = BigDecimal.valueOf(100);
    private static final String SELECT = "SELECT id, name_en, name_si, name_ta, duration_minutes, room_type_code, "
        + "staff_count, price_item_id, default_oil_code, default_temperature_c, uses_heat, active, "
        + "lock_version "
        + "FROM treatment.therapy ";

    private final JdbcTemplate jdbc;
    private final PriceListService prices;
    private final ReferenceDataService referenceData;
    private final AuditService audit;

    TherapyService(JdbcTemplate jdbc, PriceListService prices, ReferenceDataService referenceData,
            AuditService audit) {
        this.jdbc = jdbc;
        this.prices = prices;
        this.referenceData = referenceData;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<TherapyView> list() {
        return query("ORDER BY lower(name_en)");
    }

    @Transactional
    public TherapyView create(TherapyRequest request, String userId, String ip) {
        refuseIf(problems(request, null));
        long id;
        try {
            id = jdbc.queryForObject("INSERT INTO treatment.therapy (name_en, name_si, name_ta, duration_minutes, "
                    + "room_type_code, staff_count, price_item_id, default_oil_code, default_temperature_c, uses_heat, "
                    + "active) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id", Long.class, request.nameEn(),
                blankToNull(request.nameSi()), blankToNull(request.nameTa()), request.durationMinutes(),
                request.roomType(), request.staffCount(), request.priceItemId(), blankToNull(request.defaultOil()),
                request.defaultTemperatureC(), request.usesHeat(), request.active() == null || request.active());
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        record("THERAPY_CREATED", userId, ip, id, Map.of());
        return find(id);
    }

    @Transactional
    public TherapyView change(long id, TherapyRequest request, String userId, String ip) {
        TherapyView before = find(id);
        List<FieldIssue> issues = problems(request, before);
        if (request.lockVersion() == null) {
            issues.add(FieldIssue.of("lockVersion", "NotNull"));
        }
        refuseIf(issues);
        int rows;
        try {
            rows = jdbc.update("UPDATE treatment.therapy SET name_en = ?, name_si = ?, name_ta = ?, "
                    + "duration_minutes = ?, room_type_code = ?, staff_count = ?, price_item_id = ?, "
                    + "default_oil_code = ?, default_temperature_c = ?, uses_heat = ?, active = ?, "
                    + "lock_version = lock_version + 1 WHERE id = ? AND lock_version = ?", request.nameEn(), blankToNull(request.nameSi()),
                blankToNull(request.nameTa()), request.durationMinutes(), request.roomType(), request.staffCount(),
                request.priceItemId(), blankToNull(request.defaultOil()), request.defaultTemperatureC(),
                request.usesHeat(), request.active() == null ? before.active() : request.active(), id, request.lockVersion());
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        if (rows == 0) {
            throw new TherapyConflictException("The therapy was changed by someone else");
        }
        TherapyView after = find(id);
        record("THERAPY_CHANGED", userId, ip, id, Map.of("fields", changedFields(before, after)));
        return after;
    }

    /** What the field rules of {@link TherapyRequest} cannot say. A value the therapy already has may be retired. */
    private List<FieldIssue> problems(TherapyRequest request, TherapyView before) {
        List<FieldIssue> issues = new ArrayList<>();
        if (!known(ROOM_TYPES, request.roomType(), before == null ? null : before.roomType())) {
            issues.add(FieldIssue.of("roomType", "Unknown"));
        }
        String oil = blankToNull(request.defaultOil());
        if (oil != null && !known(OILS, oil, before == null ? null : before.defaultOil())) {
            issues.add(FieldIssue.of("defaultOil", "Unknown"));
        }
        BigDecimal temperature = request.defaultTemperatureC();
        if (temperature != null && (temperature.signum() <= 0 || temperature.compareTo(MAX_TEMPERATURE_C) > 0)) {
            issues.add(FieldIssue.of("defaultTemperatureC", "Range"));
        }
        boolean priced = prices.items().stream().anyMatch(item -> item.id() == request.priceItemId()
            && item.category() == PriceCategory.THERAPY);
        if (!priced) {
            issues.add(FieldIssue.of("priceItemId", "Unknown"));
        }
        return issues;
    }

    private boolean known(String list, String code, String current) {
        return code.equals(current) || referenceData.isActive(list, code);
    }

    private TherapyView find(long id) {
        return query("WHERE id = ?", id).stream().findFirst().orElseThrow(TherapyNotFoundException::new);
    }

    private List<TherapyView> query(String rest, Object... args) {
        Map<Long, BigDecimal> today = new HashMap<>();
        for (PriceItemView item : prices.items()) {
            today.put(item.id(), item.price());
        }
        return jdbc.query(SELECT + rest, (rs, row) -> new TherapyView(rs.getLong("id"), rs.getString("name_en"),
            rs.getString("name_si"), rs.getString("name_ta"), rs.getInt("duration_minutes"),
            rs.getString("room_type_code"), rs.getInt("staff_count"), rs.getLong("price_item_id"),
            today.get(rs.getLong("price_item_id")), rs.getString("default_oil_code"),
            rs.getBigDecimal("default_temperature_c"), rs.getBoolean("uses_heat"), rs.getBoolean("active"), rs.getLong("lock_version")), args);
    }

    /** The names of what differs; never the values. */
    private static String changedFields(TherapyView before, TherapyView after) {
        Map<String, Object> old = fields(before);
        return fields(after).entrySet().stream().filter(e -> !Objects.equals(e.getValue(), old.get(e.getKey())))
            .map(Map.Entry::getKey).collect(Collectors.joining(","));
    }

    private static Map<String, Object> fields(TherapyView t) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("nameEn", t.nameEn());
        fields.put("nameSi", t.nameSi());
        fields.put("nameTa", t.nameTa());
        fields.put("durationMinutes", t.durationMinutes());
        fields.put("roomType", t.roomType());
        fields.put("staffCount", t.staffCount());
        fields.put("priceItemId", t.priceItemId());
        fields.put("defaultOil", t.defaultOil());
        fields.put("defaultTemperatureC", t.defaultTemperatureC());
        fields.put("usesHeat", t.usesHeat());
        fields.put("active", t.active());
        return fields;
    }

    private void record(String action, String userId, String ip, long id, Map<String, String> details) {
        audit.record(new AuditEvent(userId, null, ip, action, "therapy", String.valueOf(id), null, null, details));
    }

    private static TherapyConflictException nameTaken() {
        return new TherapyConflictException("A therapy with this name already exists");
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
