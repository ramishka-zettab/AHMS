package com.zettab.ahms.pharmacy.catalogue;

import java.util.stream.Stream;
import java.util.Optional;
import com.zettab.ahms.shared.money.Money;
import com.zettab.ahms.billing.MedicinePriceLookup;
import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.refdata.RefItem;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The medicine catalogue: items of {@code pharmacy.item} that have a form. It never writes stock; quantities change
 * only through the ledger.
 */
@Service
public class CatalogueService implements MedicinePriceLookup {

    private static final String ENTITY = "medicine";
    private static final String CODE_SEQUENCE = "MEDICINE_CODE";
    /** The reorder level shown and changed here is the pharmacy counter's. */
    private static final String REORDER_LOCATION = "PH";

    private static final List<String> REQUIRED_COLUMNS = List.of("name_en", "form", "rx_only", "contains_metal",
        "visha", "external_only", "bought_unit", "bought_factor", "base_unit", "dispensed_unit", "cost_price",
        "sale_price", "reorder_level");
    private static final List<String> OPTIONAL_COLUMNS = List.of("name_si", "name_ta", "name_sanskrit",
        "dispensed_factor");
    private static final Set<String> TEXT_COLUMNS = Set.of("name_en", "name_si", "name_ta", "name_sanskrit");

    private static final String SELECT = "SELECT i.id, i.code, i.name_en, i.name_si, i.name_ta, i.name_sanskrit, "
        + "i.form_code, i.rx_only, i.contains_metal, i.visha, i.external_only, i.bought_unit_code, "
        + "b.factor_to_base AS bought_factor, i.base_unit_code, i.dispensed_unit_code, "
        + "d.factor_to_base AS dispensed_factor, i.cost_price, i.sale_price, r.reorder_level, i.active, "
        + "EXISTS (SELECT 1 FROM pharmacy.lot l WHERE l.item_id = i.id) "
        + "OR EXISTS (SELECT 1 FROM pharmacy.transfer_line t WHERE t.item_id = i.id) AS used, i.lock_version "
        + "FROM pharmacy.item i "
        + "JOIN pharmacy.item_unit_conversion b ON b.item_id = i.id AND b.unit_code = i.bought_unit_code "
        + "JOIN pharmacy.item_unit_conversion d ON d.item_id = i.id AND d.unit_code = i.dispensed_unit_code "
        + "LEFT JOIN pharmacy.item_reorder_level r ON r.item_id = i.id AND r.location_code = '" + REORDER_LOCATION
        + "' WHERE i.form_code IS NOT NULL";

    private static final String PRESCRIBABLE = "SELECT id, code, name_en, name_si, name_ta, dispensed_unit_code, "
        + "external_only FROM pharmacy.item WHERE form_code IS NOT NULL";

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final ReferenceDataService referenceData;
    private final SettingsService settings;
    private final NumberSequenceService numbers;
    private final SpreadsheetReader reader;

    CatalogueService(JdbcTemplate jdbc, AuditService audit, ReferenceDataService referenceData,
            SettingsService settings, NumberSequenceService numbers, SpreadsheetReader reader) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.referenceData = referenceData;
        this.settings = settings;
        this.numbers = numbers;
        this.reader = reader;
    }

    @Transactional(readOnly = true)
    public PageResult<ItemView> list(String form, PageQuery page) {
        List<Object> params = new ArrayList<>();
        String filter = "";
        if (form != null && !form.isBlank()) {
            filter = " AND i.form_code = ?";
            params.add(form);
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM pharmacy.item i WHERE i.form_code IS NOT NULL" + filter,
            Long.class, params.toArray());
        params.add(page.size());
        params.add((long) page.page() * page.size());
        List<ItemView> items = jdbc.query(SELECT + filter + " ORDER BY lower(i.name_en), i.id LIMIT ? OFFSET ?",
            (rs, i) -> map(rs), params.toArray());
        return PageResult.of(items, page, total == null ? 0 : total);
    }

    /** The active medicines, for typing in a prescription (AHMS-116). */
    @Transactional(readOnly = true)
    public List<PrescribableItem> prescribable() {
        return jdbc.query(PRESCRIBABLE + " AND active ORDER BY lower(name_en), id", CatalogueService::prescribableRow);
    }

    /** Medicines by id, inactive ones included; an id that is no medicine is left out. */
    @Transactional(readOnly = true)
    public Map<Long, PrescribableItem> medicines(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String marks = String.join(", ", ids.stream().map(id -> "?").toList());
        return jdbc.query(PRESCRIBABLE + " AND id IN (" + marks + ")", CatalogueService::prescribableRow, ids.toArray())
            .stream().collect(Collectors.toMap(PrescribableItem::itemId, item -> item));
    }

    /** What dispensing needs of each medicine, by id, inactive ones included. */
    @Transactional(readOnly = true)
    public Map<Long, DispensingItem> dispensingItems(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String marks = String.join(", ", ids.stream().map(id -> "?").toList());
        return jdbc.query("SELECT i.id, i.name_en, i.name_si, i.name_ta, i.name_sanskrit, i.base_unit_code, "
                + "c.factor_to_base FROM pharmacy.item i JOIN pharmacy.item_unit_conversion c "
                + "ON c.item_id = i.id AND c.unit_code = i.dispensed_unit_code WHERE i.id IN (" + marks + ")",
            (rs, i) -> new DispensingItem(rs.getLong("id"), rs.getString("name_en"),
                Stream.of(rs.getString("name_en"), rs.getString("name_si"), rs.getString("name_ta"),
                    rs.getString("name_sanskrit")).filter(Objects::nonNull).toList(),
                rs.getString("base_unit_code"), rs.getBigDecimal("factor_to_base")), ids.toArray())
            .stream().collect(Collectors.toMap(DispensingItem::itemId, item -> item));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Money> sellingPrice(long itemId) {
        return jdbc.queryForList("SELECT sale_price FROM pharmacy.item WHERE id = ?", BigDecimal.class, itemId)
            .stream().filter(Objects::nonNull).findFirst().map(Money::of);
    }

    private static PrescribableItem prescribableRow(ResultSet rs, int row) throws SQLException {
        return new PrescribableItem(rs.getLong("id"), rs.getString("code"), rs.getString("name_en"),
            rs.getString("name_si"), rs.getString("name_ta"), rs.getString("dispensed_unit_code"),
            rs.getBoolean("external_only"));
    }

    @Transactional(readOnly = true)
    public ItemView get(long id) {
        return jdbc.query(SELECT + " AND i.id = ?", (rs, i) -> map(rs), id).stream().findFirst()
            .orElseThrow(ItemNotFoundException::new);
    }

    @Transactional
    public ItemView create(ItemRequest request, String actor, String ip) {
        ItemValidator.Result result = validator().check(request.data());
        List<FieldIssue> issues = new ArrayList<>(result.issues());
        if (result.item().nameEn() != null && nameTaken(result.item().nameEn(), null)) {
            issues.add(FieldIssue.of("nameEn", "duplicateName"));
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        ItemView saved = insert(result.item());
        audit.record(new AuditEvent(actor, null, ip, "MEDICINE_ADDED", ENTITY, String.valueOf(saved.id()),
            null, null, Map.of("code", saved.code())));
        return saved;
    }

    @Transactional
    public ItemView update(long id, ItemRequest request, String actor, String ip) {
        // Locked so that no lot can be added between the "first use" check and the change.
        if (jdbc.queryForList("SELECT id FROM pharmacy.item WHERE id = ? AND form_code IS NOT NULL FOR UPDATE", id)
                .isEmpty()) {
            throw new ItemNotFoundException();
        }
        ItemView before = get(id);
        if (request.lockVersion() == null || request.lockVersion() != before.lockVersion()) {
            throw new ItemConflictException();
        }
        // What the medicine already uses stays valid for it after an admin deactivates it.
        ItemValidator.Result result = validator(List.of(before.boughtUnit(), before.baseUnit(), before.dispensedUnit()),
            Set.of(before.formCode())).check(request.data());
        ItemData item = result.item();
        List<FieldIssue> issues = new ArrayList<>(result.issues());
        if (item.nameEn() != null && nameTaken(item.nameEn(), id)) {
            issues.add(FieldIssue.of("nameEn", "duplicateName"));
        }
        if (before.formLocked() && !before.formCode().equals(item.formCode())) {
            issues.add(FieldIssue.of("formCode", "formLocked"));
        }
        if (!before.baseUnit().equals(item.baseUnit())) {
            issues.add(FieldIssue.of("baseUnit", "baseUnitFixed"));
        }
        if (request.active() == null) {
            issues.add(FieldIssue.of("active", "NotNull"));
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        saveUnits(id, item);
        try {
            jdbc.update("UPDATE pharmacy.item SET name_en = ?, name_si = ?, name_ta = ?, name_sanskrit = ?, "
                    + "form_code = ?, rx_only = ?, contains_metal = ?, visha = ?, external_only = ?, "
                    + "bought_unit_code = ?, dispensed_unit_code = ?, cost_price = ?, sale_price = ?, active = ?, "
                    + "lock_version = lock_version + 1 WHERE id = ?",
                item.nameEn(), item.nameSi(), item.nameTa(), item.nameSanskrit(), item.formCode(), item.rxOnly(),
                item.containsMetal(), item.visha(), item.externalOnly(), item.boughtUnit(), item.dispensedUnit(),
                item.costPrice(), item.salePrice(), request.active(), id);
        } catch (DuplicateKeyException e) {
            throw new ItemConflictException();
        }
        jdbc.update("DELETE FROM pharmacy.item_unit_conversion WHERE item_id = ? AND unit_code NOT IN (?, ?, ?)",
            id, item.boughtUnit(), item.baseUnit(), item.dispensedUnit());
        saveReorderLevel(id, item.reorderLevel());
        ItemView after = get(id);
        // Every financial action is logged with hashes of the record before and after (system plan, Audit).
        audit.record(new AuditEvent(actor, null, ip, "MEDICINE_CHANGED", ENTITY, String.valueOf(id),
            sha256(before.toString().getBytes(StandardCharsets.UTF_8)),
            sha256(after.toString().getBytes(StandardCharsets.UTF_8)),
            Map.of("code", before.code(), "fields", changedFields(before, after))));
        return after;
    }

    /** The names of the fields that differ, never their values. */
    private static String changedFields(ItemView before, ItemView after) {
        List<String> changed = new ArrayList<>();
        for (RecordComponent field : ItemView.class.getRecordComponents()) {
            if (field.getName().equals("lockVersion")) {
                continue;
            }
            try {
                Object was = field.getAccessor().invoke(before);
                Object is = field.getAccessor().invoke(after);
                if (!Objects.equals(was, is)) {
                    changed.add(field.getName());
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        return String.join(",", changed);
    }

    /** What the file would do. Writes nothing. */
    @Transactional(readOnly = true)
    public ImportReport check(byte[] file) {
        return plan(file).report(0);
    }

    /** Reads and checks the file again, then adds the good rows. Rows never change an existing medicine. */
    @Transactional
    public ImportReport importFile(byte[] file, String actor, String ip) {
        Plan plan = plan(file);
        for (ItemData item : plan.good()) {
            insert(item);
        }
        if (!plan.good().isEmpty()) {
            audit.record(new AuditEvent(actor, null, ip, "MEDICINES_IMPORTED", ENTITY, null, null, null,
                Map.of("imported", String.valueOf(plan.good().size()),
                    "rejected", String.valueOf(plan.rejected().size()), "fileSha256", sha256(file))));
        }
        return plan.report(plan.good().size());
    }

    private record Plan(int rowsRead, List<ItemData> good, List<String> unknown, List<String> missing,
            List<ImportReport.RejectedRow> rejected) {
        ImportReport report(int imported) {
            return new ImportReport(rowsRead, good.size(), imported, unknown, missing, rejected);
        }
    }

    private Plan plan(byte[] file) {
        ImportSheet sheet = ImportSheet.of(reader.read(file), REQUIRED_COLUMNS, OPTIONAL_COLUMNS);
        List<SpreadsheetReader.Row> data = sheet.data();
        List<String> unknown = sheet.unknown();
        List<String> missing = sheet.missing();
        if (!sheet.readable()) {
            return new Plan(data.size(), List.of(), unknown, missing, List.of());
        }

        ItemValidator validator = validator();
        List<ItemData> parsed = new ArrayList<>();
        List<List<FieldIssue>> problems = new ArrayList<>();
        Map<String, Integer> namesInFile = new HashMap<>();
        for (SpreadsheetReader.Row row : data) {
            List<FieldIssue> issues = new ArrayList<>();
            ItemData item = parse(sheet, row, validator, issues);
            parsed.add(item);
            problems.add(issues);
            if (item.nameEn() != null) {
                namesInFile.merge(item.nameEn().toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
        }
        List<ItemData> good = new ArrayList<>();
        List<ImportReport.RejectedRow> rejected = new ArrayList<>();
        for (int i = 0; i < data.size(); i++) {
            ItemData item = parsed.get(i);
            List<FieldIssue> issues = problems.get(i);
            if (item.nameEn() != null) {
                if (namesInFile.get(item.nameEn().toLowerCase(Locale.ROOT)) > 1) {
                    issues.add(FieldIssue.of("nameEn", "duplicateInFile"));
                } else if (nameTaken(item.nameEn(), null)) {
                    issues.add(FieldIssue.of("nameEn", "duplicateName"));
                }
            }
            if (issues.isEmpty()) {
                good.add(item);
            } else {
                rejected.add(new ImportReport.RejectedRow(data.get(i).number(), issues));
            }
        }
        return new Plan(data.size(), good, unknown, missing, rejected);
    }

    private static ItemData parse(ImportSheet sheet, SpreadsheetReader.Row row, ItemValidator validator,
            List<FieldIssue> issues) {
        Map<String, String> values = sheet.values(row, TEXT_COLUMNS, issues);
        ItemData raw = new ItemData(values.get("name_en"), values.get("name_si"), values.get("name_ta"),
            values.get("name_sanskrit"), upper(values.get("form")), flag(values, "rx_only", issues),
            flag(values, "contains_metal", issues), flag(values, "visha", issues),
            flag(values, "external_only", issues), upper(values.get("bought_unit")),
            decimal(values, "bought_factor", issues), upper(values.get("base_unit")),
            upper(values.get("dispensed_unit")), decimal(values, "dispensed_factor", issues),
            decimal(values, "cost_price", issues), decimal(values, "sale_price", issues),
            decimal(values, "reorder_level", issues));
        ItemValidator.Result result = validator.check(raw);
        // One message per field: what was wrong with the cell itself says more than "required".
        Set<String> reported = issues.stream().map(FieldIssue::field).collect(Collectors.toSet());
        result.issues().stream().filter(i -> !reported.contains(i.field())).forEach(issues::add);
        return result.item();
    }

    private static String upper(String value) {
        return value == null ? null : value.toUpperCase(Locale.ROOT);
    }

    private static Boolean flag(Map<String, String> values, String column, List<FieldIssue> issues) {
        String value = upper(values.get(column));
        if (value == null) {
            return null;
        }
        if (value.equals("YES") || value.equals("NO")) {
            return value.equals("YES");
        }
        issues.add(FieldIssue.of(ImportSheet.field(column), "yesOrNo"));
        return null;
    }

    /** Plain decimals only: no exponent and no thousands separator, which mean different things in different places. */
    private static BigDecimal decimal(Map<String, String> values, String column, List<FieldIssue> issues) {
        String value = values.get(column);
        if (value == null) {
            return null;
        }
        if (!value.matches("-?\\d{1,15}(\\.\\d{1,15})?")) {
            issues.add(FieldIssue.of(ImportSheet.field(column), "Digits"));
            return null;
        }
        return new BigDecimal(value);
    }

    private ItemValidator validator() {
        return validator(List.of(), Set.of());
    }

    private ItemValidator validator(List<String> unitsInUse, Set<String> formsInUse) {
        int maxConversion = settings.integer(SettingKeys.LIMITS_MEDICINE_CONVERSION_MAX)
            // Unset means no factor above one is accepted, rather than any.
            .orElse(1);
        Set<String> units = new HashSet<>(activeCodes("stock_unit"));
        units.addAll(unitsInUse);
        Set<String> forms = new HashSet<>(activeCodes("medicine_form"));
        forms.addAll(formsInUse);
        return new ItemValidator(units, forms, maxConversion);
    }

    private Set<String> activeCodes(String list) {
        return referenceData.activeSnapshot().lists().stream().filter(l -> l.key().equals(list))
            .flatMap(l -> l.items().stream()).map(RefItem::code).collect(Collectors.toSet());
    }

    private boolean nameTaken(String name, Long exceptId) {
        return !jdbc.queryForList("SELECT 1 FROM pharmacy.item WHERE form_code IS NOT NULL AND lower(name_en) = lower(?) "
            + "AND id IS DISTINCT FROM ?::bigint", name, exceptId).isEmpty();
    }

    private ItemView insert(ItemData item) {
        String code = numbers.next(CODE_SEQUENCE);
        registerUnits(item);
        Long id;
        try {
            id = jdbc.queryForObject("INSERT INTO pharmacy.item (code, name_en, name_si, name_ta, name_sanskrit, "
                    + "form_code, rx_only, contains_metal, visha, external_only, bought_unit_code, base_unit_code, "
                    + "dispensed_unit_code, cost_price, sale_price) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
                Long.class, code, item.nameEn(), item.nameSi(), item.nameTa(), item.nameSanskrit(), item.formCode(),
                item.rxOnly(), item.containsMetal(), item.visha(), item.externalOnly(), item.boughtUnit(),
                item.baseUnit(), item.dispensedUnit(), item.costPrice(), item.salePrice());
        } catch (DuplicateKeyException e) {
            throw new ItemConflictException();
        }
        saveUnits(id, item);
        saveReorderLevel(id, item.reorderLevel());
        return get(id);
    }

    /** A unit added on the reference data screen is usable at once, not only after the next start (AHMS-72). */
    private void registerUnits(ItemData item) {
        for (String unit : List.of(item.boughtUnit(), item.baseUnit(), item.dispensedUnit())) {
            jdbc.update("INSERT INTO pharmacy.unit (code) VALUES (?) ON CONFLICT (code) DO NOTHING", unit);
        }
    }

    private void saveUnits(long id, ItemData item) {
        registerUnits(item);
        conversion(id, item.baseUnit(), BigDecimal.ONE);
        conversion(id, item.boughtUnit(), item.boughtFactor());
        conversion(id, item.dispensedUnit(), item.dispensedFactor());
    }

    private void conversion(long id, String unit, BigDecimal factor) {
        jdbc.update("INSERT INTO pharmacy.item_unit_conversion (item_id, unit_code, factor_to_base) VALUES (?, ?, ?) "
            + "ON CONFLICT (item_id, unit_code) DO UPDATE SET factor_to_base = EXCLUDED.factor_to_base",
            id, unit, factor);
    }

    private void saveReorderLevel(long id, BigDecimal level) {
        jdbc.update("INSERT INTO pharmacy.item_reorder_level (item_id, location_code, reorder_level) VALUES (?, ?, ?) "
            + "ON CONFLICT (item_id, location_code) DO UPDATE SET reorder_level = EXCLUDED.reorder_level",
            id, REORDER_LOCATION, level);
    }

    private static String sha256(byte[] file) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ItemView map(ResultSet rs) throws SQLException {
        return new ItemView(rs.getLong("id"), rs.getString("code"), rs.getString("name_en"), rs.getString("name_si"),
            rs.getString("name_ta"), rs.getString("name_sanskrit"), rs.getString("form_code"),
            rs.getBoolean("rx_only"), rs.getBoolean("contains_metal"), rs.getBoolean("visha"),
            rs.getBoolean("external_only"), rs.getString("bought_unit_code"), rs.getBigDecimal("bought_factor"),
            rs.getString("base_unit_code"), rs.getString("dispensed_unit_code"),
            rs.getBigDecimal("dispensed_factor"), rs.getBigDecimal("cost_price"), rs.getBigDecimal("sale_price"),
            rs.getBigDecimal("reorder_level"), rs.getBoolean("active"), rs.getBoolean("used"),
            rs.getLong("lock_version"));
    }
}
