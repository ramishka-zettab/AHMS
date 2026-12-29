package com.zettab.ahms.pharmacy;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.StoreAccess;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The raw materials of the manufacturing store (AHMS-21). Each is an item of the shared stock engine plus its kind and
 * reorder level. Only users of Store 2 may read or change them.
 */
@Service
public class RawMaterialService {

    private static final String STORE = "S2";
    private static final String READ_KEY = "store2.view";
    private static final String WRITE_KEY = "store2.receive";
    private static final String KIND_LIST = "raw_material_kind";
    /** Followed by the kind code in lower case. Only the seeded kinds have such a setting. */
    private static final String SHELF_LIFE_SETTING = "limits.shelf_life_";
    /** Grams or millilitres in one of each metric unit, by the base unit it converts to. */
    private static final Map<String, Map<String, BigDecimal>> METRIC = Map.of(
        "G", Map.of("G", BigDecimal.ONE, "KG", BigDecimal.valueOf(1000)),
        "ML", Map.of("ML", BigDecimal.ONE, "L", BigDecimal.valueOf(1000)));

    private static final String SELECT = """
        SELECT i.id, i.code, i.name_en, i.name_si, r.kind_code, i.base_unit_code, i.bought_unit_code,
               b.factor_to_base AS bundle_weight, p.factor_to_base AS piece_weight, r.reorder_level,
               i.contains_metal, i.visha, i.external_only, i.active, i.lock_version
        FROM pharmacy.raw_material r
        JOIN pharmacy.item i ON i.id = r.item_id
        LEFT JOIN pharmacy.item_unit_conversion b ON b.item_id = i.id AND b.unit_code = 'BUNDLE'
        LEFT JOIN pharmacy.item_unit_conversion p ON p.item_id = i.id AND p.unit_code = 'PIECE'
        """;

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final ReferenceDataService referenceData;
    private final SettingsService settings;

    RawMaterialService(JdbcTemplate jdbc, AuditService audit, ReferenceDataService referenceData,
            SettingsService settings) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.referenceData = referenceData;
        this.settings = settings;
    }

    public PageResult<RawMaterialView> list(PageQuery page, AhmsPrincipal principal) {
        requireRead(principal);
        long total = jdbc.queryForObject("SELECT count(*) FROM pharmacy.raw_material", Long.class);
        List<RawMaterialView> items = jdbc.query(SELECT + "ORDER BY lower(i.name_en), i.id LIMIT ? OFFSET ?",
            (rs, n) -> view(rs), page.size(), (long) page.page() * page.size());
        return PageResult.of(items, page, total);
    }

    public RawMaterialView get(long id, AhmsPrincipal principal) {
        requireRead(principal);
        return find(id);
    }

    @Transactional
    public RawMaterialView create(RawMaterialRequest request, AhmsPrincipal principal, String ip) {
        requireWrite(principal);
        refuseIf(problems(request, null));
        if (codeTaken(request.code())) {
            throw new RawMaterialConflictException("The code is already used");
        }
        return find(insert(request, principal.userId(), ip));
    }

    @Transactional
    public RawMaterialView change(long id, RawMaterialRequest request, AhmsPrincipal principal, String ip) {
        requireWrite(principal);
        RawMaterialView before = find(id);
        List<FieldIssue> issues = problems(request, before.kind());
        if (!before.code().equals(request.code())) {
            issues.add(FieldIssue.of("code", "Immutable"));
        }
        if (!before.baseUnit().equals(request.baseUnit())) {
            issues.add(FieldIssue.of("baseUnit", "Immutable"));
        }
        if (request.lockVersion() == null) {
            issues.add(FieldIssue.of("lockVersion", "NotNull"));
        }
        refuseIf(issues);
        // Before the item: a default unit must have its conversion (checked at commit).
        conversions(id, request);
        int rows = jdbc.update("UPDATE pharmacy.item SET name_en = ?, name_si = ?, bought_unit_code = ?, "
                + "contains_metal = ?, visha = ?, external_only = ?, active = ?, lock_version = lock_version + 1 "
                + "WHERE id = ? AND lock_version = ?",
            request.nameEn(), blankToNull(request.nameSi()), request.boughtUnit(), request.containsMetal(),
            request.visha(), request.externalOnly(), request.active() == null ? before.active() : request.active(), id,
            request.lockVersion());
        if (rows == 0) {
            throw new RawMaterialConflictException("The material was changed by someone else");
        }
        jdbc.update("UPDATE pharmacy.raw_material SET kind_code = ?, reorder_level = ?::numeric WHERE item_id = ?",
            request.kind(), request.reorderLevel(), id);
        RawMaterialView after = find(id);
        audit.record(new AuditEvent(principal.userId(), null, ip, "RAW_MATERIAL_CHANGED", "raw_material",
            String.valueOf(id), hash(before), hash(after),
            Map.of("code", after.code(), "kind", after.kind(), "fields", changedFields(before, after))));
        return after;
    }

    /** What is wrong that the field rules of {@link RawMaterialRequest} cannot say. */
    List<FieldIssue> problems(RawMaterialRequest request, String currentKind) {
        List<FieldIssue> issues = new ArrayList<>();
        String kind = request.kind();
        boolean known = kind != null && (kind.equals(currentKind) || referenceData.find(KIND_LIST).stream()
            .flatMap(list -> list.items().stream())
            .anyMatch(item -> item.code().equals(kind) && item.active()));
        if (!known) {
            issues.add(FieldIssue.of("kind", "Unknown"));
        }
        Map<String, BigDecimal> metric = request.baseUnit() == null ? null : METRIC.get(request.baseUnit());
        if (metric == null) {
            return issues;   // the field rule already refuses the base unit
        }
        boolean solid = request.baseUnit().equals("G");
        if (!solid && request.bundleWeight() != null) {
            issues.add(FieldIssue.of("bundleWeight", "OnlyForGrams"));
        }
        if (!solid && request.pieceWeight() != null) {
            issues.add(FieldIssue.of("pieceWeight", "OnlyForGrams"));
        }
        String bought = request.boughtUnit();
        boolean fits = bought == null || metric.containsKey(bought) || solid && (
            bought.equals("BUNDLE") && request.bundleWeight() != null
            || bought.equals("PIECE") && request.pieceWeight() != null);
        if (!fits) {
            issues.add(FieldIssue.of("boughtUnit", "NoConversion"));
        }
        return issues;
    }

    boolean codeTaken(String code) {
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pharmacy.item WHERE code = ?)", Boolean.class, code);
    }

    /** Writes a request already checked; the caller holds the transaction. */
    long insert(RawMaterialRequest request, String actor, String ip) {
        // No row comes back when another request took the code after it was checked.
        long id = jdbc.queryForList("INSERT INTO pharmacy.item (code, name_en, name_si, rx_only, contains_metal, "
                + "visha, external_only, bought_unit_code, base_unit_code, dispensed_unit_code, active) "
                + "VALUES (?, ?, ?, false, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT (code) DO NOTHING RETURNING id", Long.class,
            request.code(), request.nameEn(), blankToNull(request.nameSi()), request.containsMetal(),
            request.visha(), request.externalOnly(), request.boughtUnit(), request.baseUnit(), request.baseUnit(),
            request.active() == null || request.active()).stream().findFirst()
            .orElseThrow(() -> new RawMaterialConflictException("The code is already used"));
        conversions(id, request);
        jdbc.update("INSERT INTO pharmacy.raw_material (item_id, kind_code, reorder_level) VALUES (?, ?, ?::numeric)",
            id, request.kind(), request.reorderLevel());
        audit.record(new AuditEvent(actor, null, ip, "RAW_MATERIAL_CREATED", "raw_material", String.valueOf(id), null,
            hash(find(id)), Map.of("code", request.code(), "kind", request.kind())));
        return id;
    }

    void requireWrite(AhmsPrincipal principal) {
        DataScope.of(principal).requireStore(STORE, StoreAccess.WRITE, WRITE_KEY);
    }

    private void requireRead(AhmsPrincipal principal) {
        DataScope.of(principal).requireStore(STORE, StoreAccess.READ, READ_KEY);
    }

    /** The metric units of the base unit, plus a bundle or piece that has a weight; the two are replaced each time. */
    private void conversions(long id, RawMaterialRequest request) {
        Map<String, BigDecimal> wanted = new LinkedHashMap<>(METRIC.get(request.baseUnit()));
        if (request.bundleWeight() != null) {
            wanted.put("BUNDLE", request.bundleWeight());
        }
        if (request.pieceWeight() != null) {
            wanted.put("PIECE", request.pieceWeight());
        }
        jdbc.update("DELETE FROM pharmacy.item_unit_conversion WHERE item_id = ? AND unit_code IN ('BUNDLE', 'PIECE')",
            id);
        wanted.forEach((unit, factor) -> jdbc.update("INSERT INTO pharmacy.item_unit_conversion "
            + "(item_id, unit_code, factor_to_base) VALUES (?, ?, ?::numeric) "
            + "ON CONFLICT (item_id, unit_code) DO NOTHING", id, unit, factor));
    }

    private RawMaterialView find(long id) {
        return jdbc.query(SELECT + "WHERE i.id = ?", (rs, n) -> view(rs), id).stream().findFirst()
            .orElseThrow(RawMaterialNotFoundException::new);
    }

    private RawMaterialView view(ResultSet rs) throws SQLException {
        String kind = rs.getString("kind_code");
        return new RawMaterialView(rs.getLong("id"), rs.getString("code"), rs.getString("name_en"),
            rs.getString("name_si"), kind, rs.getString("base_unit_code"), rs.getString("bought_unit_code"),
            number(rs, "bundle_weight"), number(rs, "piece_weight"), number(rs, "reorder_level"),
            rs.getBoolean("contains_metal"), rs.getBoolean("visha"), rs.getBoolean("external_only"),
            rs.getBoolean("active"), rs.getLong("lock_version"),
            settings.integerIfDefined(SHELF_LIFE_SETTING + kind.toLowerCase(Locale.ROOT))
                .orElse(null));
    }

    private static BigDecimal number(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? null : new BigDecimal(value.stripTrailingZeros().toPlainString());
    }

    /** The names of what differs, for the audit details; never the values. */
    private static String changedFields(RawMaterialView before, RawMaterialView after) {
        Map<String, Object> old = fields(before);
        return fields(after).entrySet().stream()
            .filter(e -> !Objects.equals(e.getValue(), old.get(e.getKey())))
            .map(Map.Entry::getKey)
            .collect(Collectors.joining(","));
    }

    /** What a user can change, in a fixed order. */
    private static Map<String, Object> fields(RawMaterialView m) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("nameEn", m.nameEn());
        fields.put("nameSi", m.nameSi());
        fields.put("kind", m.kind());
        fields.put("boughtUnit", m.boughtUnit());
        fields.put("bundleWeight", m.bundleWeight());
        fields.put("pieceWeight", m.pieceWeight());
        fields.put("reorderLevel", m.reorderLevel());
        fields.put("containsMetal", m.containsMetal());
        fields.put("visha", m.visha());
        fields.put("externalOnly", m.externalOnly());
        fields.put("active", m.active());
        return fields;
    }

    private static String hash(RawMaterialView material) {
        String text = fields(material).values().stream().map(String::valueOf).collect(Collectors.joining("\u0001"));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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
