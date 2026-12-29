package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.pharmacy.LotState;
import com.zettab.ahms.pharmacy.MovementType;
import com.zettab.ahms.pharmacy.NewLot;
import com.zettab.ahms.pharmacy.StockLine;
import com.zettab.ahms.pharmacy.StockPosting;
import com.zettab.ahms.pharmacy.StockService;
import com.zettab.ahms.shared.error.FieldIssue;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The stock already on the counter's shelves when the system starts. Each good row becomes a receipt into a batch the
 * counter does not have yet, at the medicine's cost price; all of them are posted together or not at all. Nothing is
 * assumed: a row without its batch number or expiry date is rejected.
 */
@Service
class OpeningStockService {

    private static final String LOCATION = "PH";
    private static final String REF_TYPE = "OPENING_STOCK";
    private static final List<String> COLUMNS = List.of("name_en", "batch_no", "expiry_date", "quantity", "unit");
    private static final Set<String> TEXT_COLUMNS = Set.of("name_en", "batch_no");
    private static final int BATCH_MAX = 60;
    /** yyyy-mm-dd only: the date parser also takes signed years the database cannot hold. */
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    /** The scales and sizes of the stock columns: quantities numeric(12,3), costs numeric(14,4). */
    private static final int QTY_SCALE = 3;
    private static final int QTY_INTEGER_DIGITS = 9;
    private static final int COST_SCALE = 4;

    private final JdbcTemplate jdbc;
    private final StockService stock;
    private final AuditService audit;
    private final SpreadsheetReader reader;
    private final Clock clock;

    OpeningStockService(JdbcTemplate jdbc, StockService stock, AuditService audit, SpreadsheetReader reader,
            Clock clock) {
        this.jdbc = jdbc;
        this.stock = stock;
        this.audit = audit;
        this.reader = reader;
        this.clock = clock;
    }

    /** What the file would do. Writes nothing. */
    @Transactional(readOnly = true)
    public ImportReport check(byte[] file) {
        return plan(file).report(0);
    }

    /** Reads and checks the file again, then posts the good rows. */
    @Transactional
    public ImportReport importFile(byte[] file, String actor, String ip) {
        // One import at a time, so two cannot both find a batch new and add its quantity twice.
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))", rs -> null, REF_TYPE);
        Plan plan = plan(file);
        if (plan.good().isEmpty()) {
            return plan.report(0);
        }
        String sha = sha256(file);
        stock.post(new StockPosting("opening-" + UUID.randomUUID(), REF_TYPE, sha, actor, null, plan.good()));
        audit.record(new AuditEvent(actor, null, ip, "OPENING_STOCK_IMPORTED", "stock_ledger", null, null, null,
            Map.of("imported", String.valueOf(plan.good().size()),
                "rejected", String.valueOf(plan.rejected().size()), "fileSha256", sha)));
        return plan.report(plan.good().size());
    }

    private record Plan(int rowsRead, List<StockLine> good, List<String> unknown, List<String> missing,
            List<ImportReport.RejectedRow> rejected) {
        ImportReport report(int imported) {
            return new ImportReport(rowsRead, good.size(), imported, unknown, missing, rejected);
        }
    }

    private record Medicine(long id, boolean active, String baseUnit, String dispensedUnit, BigDecimal costPrice) {
    }

    /** A row that may be posted, with its issues so far. {@code line} is null when the row already has one. */
    private record Parsed(int number, String batchKey, StockLine line, List<FieldIssue> issues) {
    }

    private Plan plan(byte[] file) {
        ImportSheet sheet = ImportSheet.of(reader.read(file), COLUMNS, List.of());
        if (!sheet.readable()) {
            return new Plan(sheet.data().size(), List.of(), sheet.unknown(), sheet.missing(), List.of());
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), NumberSequenceService.HOSPITAL_ZONE);
        List<Parsed> parsed = new ArrayList<>();
        Map<String, Integer> batchesInFile = new HashMap<>();
        for (SpreadsheetReader.Row row : sheet.data()) {
            Parsed one = parse(sheet, row, today);
            parsed.add(one);
            if (one.batchKey() != null) {
                batchesInFile.merge(one.batchKey(), 1, Integer::sum);
            }
        }
        List<StockLine> good = new ArrayList<>();
        List<ImportReport.RejectedRow> rejected = new ArrayList<>();
        for (Parsed one : parsed) {
            if (one.batchKey() != null && batchesInFile.get(one.batchKey()) > 1) {
                one.issues().add(FieldIssue.of("batchNo", "duplicateBatch"));
            }
            if (one.issues().isEmpty()) {
                good.add(one.line());
            } else {
                rejected.add(new ImportReport.RejectedRow(one.number(), one.issues()));
            }
        }
        return new Plan(sheet.data().size(), good, sheet.unknown(), sheet.missing(), rejected);
    }

    private Parsed parse(ImportSheet sheet, SpreadsheetReader.Row row, LocalDate today) {
        List<FieldIssue> issues = new ArrayList<>();
        Map<String, String> values = sheet.values(row, TEXT_COLUMNS, issues);
        // One message per field: what was wrong with the cell itself says more than "required".
        Set<String> reported = new HashSet<>();
        issues.forEach(i -> reported.add(i.field()));
        for (String column : COLUMNS) {
            if (!values.containsKey(column) && !reported.contains(ImportSheet.field(column))) {
                issues.add(FieldIssue.of(ImportSheet.field(column), "NotBlank"));
            }
        }

        Medicine medicine = null;
        if (values.containsKey("name_en")) {
            // Spaces are tidied as the catalogue tidied them when it saved the name.
            medicine = find(ItemValidator.tidy(values.get("name_en")));
            if (medicine == null) {
                issues.add(FieldIssue.of("nameEn", "unknownMedicine"));
            } else if (!medicine.active()) {
                issues.add(FieldIssue.of("nameEn", "inactiveMedicine"));
            }
        }
        String batch = values.get("batch_no");
        if (batch != null && batch.length() > BATCH_MAX) {
            issues.add(FieldIssue.of("batchNo", "Size"));
            batch = null;
        }
        LocalDate expiry = expiry(values.get("expiry_date"), today, issues);
        BigDecimal quantity = quantity(values.get("quantity"), issues);

        String batchKey = null;
        if (medicine != null && batch != null) {
            batchKey = medicine.id() + "/" + batch.toLowerCase(Locale.ROOT);
            if (hasBatch(medicine.id(), batch)) {
                issues.add(FieldIssue.of("batchNo", "lotExists"));
            }
        }
        BigDecimal inBaseUnit = null;
        if (medicine != null && values.containsKey("unit")) {
            BigDecimal factor = factor(medicine.id(), values.get("unit").toUpperCase(Locale.ROOT));
            if (factor == null) {
                issues.add(FieldIssue.of("unit", "unitNotOfItem"));
            } else if (quantity != null) {
                inBaseUnit = quantity.multiply(factor).stripTrailingZeros();
                if (inBaseUnit.scale() > QTY_SCALE || inBaseUnit.precision() - inBaseUnit.scale() > QTY_INTEGER_DIGITS) {
                    issues.add(FieldIssue.of("quantity", "Digits"));
                }
            }
        }
        if (!issues.isEmpty()) {
            return new Parsed(row.number(), batchKey, null, issues);
        }
        BigDecimal costPerBase = medicine.costPrice()
            .divide(factor(medicine.id(), medicine.dispensedUnit()), COST_SCALE, RoundingMode.HALF_UP);
        NewLot lot = new NewLot(medicine.id(), LOCATION, batch, expiry, LotState.AVAILABLE);
        return new Parsed(row.number(), batchKey,
            StockLine.intoLot(MovementType.RECEIPT, lot, inBaseUnit, medicine.baseUnit(), costPerBase), issues);
    }

    private static LocalDate expiry(String value, LocalDate today, List<FieldIssue> issues) {
        if (value == null) {
            return null;
        }
        LocalDate expiry;
        try {
            if (!DATE.matcher(value).matches()) {
                issues.add(FieldIssue.of("expiryDate", "dateFormat"));
                return null;
            }
            expiry = LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            issues.add(FieldIssue.of("expiryDate", "dateFormat"));
            return null;
        }
        // Usable through its expiry date. Expired goods come off the shelf; they are not stock to start with.
        if (expiry.isBefore(today)) {
            issues.add(FieldIssue.of("expiryDate", "expired"));
        }
        return expiry;
    }

    /** Plain decimals only, as in the medicine list. */
    private static BigDecimal quantity(String value, List<FieldIssue> issues) {
        if (value == null) {
            return null;
        }
        if (!value.matches("-?\\d{1,15}(\\.\\d{1,15})?")) {
            issues.add(FieldIssue.of("quantity", "Digits"));
            return null;
        }
        BigDecimal quantity = new BigDecimal(value);
        if (quantity.signum() <= 0) {
            issues.add(FieldIssue.of("quantity", "Positive"));
            return null;
        }
        return quantity;
    }

    /** Locked against a change of its units or cost until the posting is written. */
    private Medicine find(String name) {
        // A read-only transaction, the check, may not lock rows.
        String lock = TransactionSynchronizationManager.isCurrentTransactionReadOnly() ? "" : " FOR SHARE";
        return jdbc.query("SELECT id, active, base_unit_code, dispensed_unit_code, cost_price FROM pharmacy.item "
                + "WHERE form_code IS NOT NULL AND lower(name_en) = lower(?)" + lock,
            (rs, i) -> new Medicine(rs.getLong("id"), rs.getBoolean("active"), rs.getString("base_unit_code"),
                rs.getString("dispensed_unit_code"), rs.getBigDecimal("cost_price")), name)
            .stream().findFirst().orElse(null);
    }

    private BigDecimal factor(long itemId, String unit) {
        return jdbc.queryForList("SELECT factor_to_base FROM pharmacy.item_unit_conversion "
            + "WHERE item_id = ? AND unit_code = ?", BigDecimal.class, itemId, unit).stream().findFirst().orElse(null);
    }

    private boolean hasBatch(long itemId, String batch) {
        return !jdbc.queryForList("SELECT 1 FROM pharmacy.lot WHERE item_id = ? AND location_code = ? "
            + "AND lower(lot_no) = lower(?) AND retired_at IS NULL", itemId, LOCATION, batch).isEmpty();
    }

    private static String sha256(byte[] file) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
