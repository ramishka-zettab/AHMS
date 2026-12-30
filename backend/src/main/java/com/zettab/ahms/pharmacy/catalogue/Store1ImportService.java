package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.shared.error.FieldIssue;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The Head Office store's item list: which catalogue medicines Store 1 keeps, how they come in cartons and when they
 * are low. A product the catalogue does not have is reported, never created. Importing again updates the listed items
 * and leaves the others. It writes no stock.
 */
@Service
class Store1ImportService {

    private static final String LOCATION = "S1";
    private static final List<String> COLUMNS = List.of("name_en", "unit", "carton_size", "reorder_level");
    private static final Set<String> TEXT_COLUMNS = Set.of("name_en");
    /** numeric(12,3), the size of both stored quantities. */
    private static final int SCALE = 3;
    private static final int INTEGER_DIGITS = 9;

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final SpreadsheetReader reader;

    Store1ImportService(JdbcTemplate jdbc, AuditService audit, SpreadsheetReader reader) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.reader = reader;
    }

    /** What the file would do. Writes nothing. */
    @Transactional(readOnly = true)
    public ImportReport check(byte[] file) {
        return plan(file).report(0);
    }

    /** Reads and checks the file again, then saves the good rows. */
    @Transactional
    public ImportReport importFile(byte[] file, String actor, String ip) {
        // One import at a time: two lists naming the same items in another order would deadlock.
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))", rs -> null, "STORE1_ITEMS_IMPORT");
        Plan plan = plan(file);
        for (Line line : plan.good()) {
            jdbc.update("INSERT INTO pharmacy.store1_item (item_id, unit_code, carton_size) VALUES (?, ?, ?) "
                    + "ON CONFLICT (item_id) DO UPDATE SET unit_code = EXCLUDED.unit_code, "
                    + "carton_size = EXCLUDED.carton_size",
                line.itemId(), line.unit(), line.cartonSize());
            jdbc.update("INSERT INTO pharmacy.item_reorder_level (item_id, location_code, reorder_level) "
                    + "VALUES (?, ?, ?) ON CONFLICT (item_id, location_code) DO UPDATE SET "
                    + "reorder_level = EXCLUDED.reorder_level",
                line.itemId(), LOCATION, line.reorderInBase());
        }
        if (!plan.good().isEmpty()) {
            audit.record(new AuditEvent(actor, null, ip, "STORE1_ITEMS_IMPORTED", "store1_item", null, null, null,
                Map.of("imported", String.valueOf(plan.good().size()),
                    "rejected", String.valueOf(plan.rejected().size()), "fileSha256", sha256(file))));
        }
        return plan.report(plan.good().size());
    }

    private record Line(long itemId, String unit, BigDecimal cartonSize, BigDecimal reorderInBase) {
    }

    private record Plan(int rowsRead, List<Line> good, List<String> unknown, List<String> missing,
            List<ImportReport.RejectedRow> rejected) {
        ImportReport report(int imported) {
            return new ImportReport(rowsRead, good.size(), imported, unknown, missing, rejected);
        }
    }

    private Plan plan(byte[] file) {
        ImportSheet sheet = ImportSheet.of(reader.read(file), COLUMNS, List.of());
        if (!sheet.readable()) {
            return new Plan(sheet.data().size(), List.of(), sheet.unknown(), sheet.missing(), List.of());
        }
        List<Map<String, String>> rows = new ArrayList<>();
        List<List<FieldIssue>> problems = new ArrayList<>();
        Map<String, Integer> namesInFile = new HashMap<>();
        for (SpreadsheetReader.Row row : sheet.data()) {
            List<FieldIssue> issues = new ArrayList<>();
            Map<String, String> values = sheet.values(row, TEXT_COLUMNS, issues);
            rows.add(values);
            problems.add(issues);
            if (values.containsKey("name_en")) {
                namesInFile.merge(values.get("name_en").toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
        }
        List<Line> good = new ArrayList<>();
        List<ImportReport.RejectedRow> rejected = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            List<FieldIssue> issues = problems.get(i);
            Line line = check(rows.get(i), namesInFile, issues);
            if (issues.isEmpty()) {
                good.add(line);
            } else {
                rejected.add(new ImportReport.RejectedRow(sheet.data().get(i).number(), issues));
            }
        }
        return new Plan(sheet.data().size(), good, sheet.unknown(), sheet.missing(), rejected);
    }

    /** Adds what is wrong with the row to {@code issues}; the line is null when anything is. */
    private Line check(Map<String, String> values, Map<String, Integer> namesInFile, List<FieldIssue> issues) {
        // One message per field: what was wrong with the cell itself says more than "required".
        Set<String> reported = new HashSet<>();
        issues.forEach(i -> reported.add(i.field()));
        for (String column : COLUMNS) {
            if (!values.containsKey(column) && !reported.contains(ImportSheet.field(column))) {
                issues.add(FieldIssue.of(ImportSheet.field(column), "NotBlank"));
            }
        }

        Long itemId = null;
        String name = values.get("name_en");
        if (name != null) {
            // Locked against a change of its units or a deactivation until saved. The check is read-only and may not.
            String lock = TransactionSynchronizationManager.isCurrentTransactionReadOnly() ? "" : " FOR SHARE";
            List<Map<String, Object>> found = jdbc.queryForList(
                "SELECT id, active FROM pharmacy.item WHERE form_code IS NOT NULL AND lower(name_en) = lower(?)" + lock,
                name);
            if (found.isEmpty()) {
                issues.add(FieldIssue.of("nameEn", "unknownMedicine"));
            } else if (!(Boolean) found.get(0).get("active")) {
                issues.add(FieldIssue.of("nameEn", "inactiveMedicine"));
            } else if (namesInFile.get(name.toLowerCase(Locale.ROOT)) > 1) {
                issues.add(FieldIssue.of("nameEn", "duplicateInFile"));
            } else {
                itemId = (Long) found.get(0).get("id");
            }
        }

        BigDecimal cartonSize = number(values, "carton_size", issues);
        if (cartonSize != null && cartonSize.signum() <= 0) {
            issues.add(FieldIssue.of("cartonSize", "Positive"));
        }
        BigDecimal reorder = number(values, "reorder_level", issues);
        if (reorder != null && reorder.signum() < 0) {
            issues.add(FieldIssue.of("reorderLevel", "PositiveOrZero"));
        }

        String unit = values.containsKey("unit") ? values.get("unit").toUpperCase(Locale.ROOT) : null;
        BigDecimal inBase = null;
        if (itemId != null && unit != null) {
            List<BigDecimal> factor = jdbc.queryForList("SELECT factor_to_base FROM pharmacy.item_unit_conversion "
                + "WHERE item_id = ? AND unit_code = ?", BigDecimal.class, itemId, unit);
            if (factor.isEmpty()) {
                issues.add(FieldIssue.of("unit", "unitNotOfItem"));
            } else if (reorder != null) {
                inBase = reorder.multiply(factor.get(0));
                if (!fits(inBase)) {
                    issues.add(FieldIssue.of("reorderLevel", "Digits"));
                }
            }
        }
        return issues.isEmpty() ? new Line(itemId, unit, cartonSize, inBase) : null;
    }

    /** Plain decimals only, as in the other imports. Null when absent or not usable. */
    private static BigDecimal number(Map<String, String> values, String column, List<FieldIssue> issues) {
        String value = values.get(column);
        if (value == null) {
            return null;
        }
        if (!value.matches("-?\\d{1,15}(\\.\\d{1,15})?") || !fits(new BigDecimal(value))) {
            issues.add(FieldIssue.of(ImportSheet.field(column), "Digits"));
            return null;
        }
        return new BigDecimal(value);
    }

    private static boolean fits(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() <= SCALE && stripped.precision() - stripped.scale() <= INTEGER_DIGITS;
    }

    private static String sha256(byte[] file) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
