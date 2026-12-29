package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.shared.error.FieldIssue;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** The catalogue rules, shared by the screen and the import so that they cannot differ. */
final class ItemValidator {

    static final int NAME_MAX = 200;
    private static final int QUANTITY_SCALE = 3;
    private static final int COST_SCALE = 4;
    private static final int PRICE_SCALE = 2;
    private static final int MAX_WRITTEN_SCALE = 20;
    // What the columns can hold: numeric(12,3), numeric(14,4) and numeric(14,2).
    private static final BigDecimal QUANTITY_LIMIT = BigDecimal.TEN.pow(9);
    private static final BigDecimal COST_LIMIT = BigDecimal.TEN.pow(10);
    private static final BigDecimal PRICE_LIMIT = BigDecimal.TEN.pow(12);

    /** The tidied item, and what is wrong with it. The item is only for saving when there are no issues. */
    record Result(ItemData item, List<FieldIssue> issues) {
    }

    private final Set<String> units;
    private final Set<String> forms;
    private final BigDecimal maxConversion;

    ItemValidator(Set<String> units, Set<String> forms, int maxConversion) {
        this.units = units;
        this.forms = forms;
        this.maxConversion = BigDecimal.valueOf(maxConversion);
    }

    Result check(ItemData in) {
        List<FieldIssue> issues = new ArrayList<>();
        String nameEn = tidy(in.nameEn());
        if (nameEn == null) {
            issues.add(FieldIssue.of("nameEn", "NotBlank"));
        }
        String nameSi = tidy(in.nameSi());
        String nameTa = tidy(in.nameTa());
        String sanskrit = tidy(in.nameSanskrit());
        maxLength(issues, "nameEn", nameEn);
        maxLength(issues, "nameSi", nameSi);
        maxLength(issues, "nameTa", nameTa);
        maxLength(issues, "nameSanskrit", sanskrit);

        code(issues, "formCode", in.formCode(), forms);
        required(issues, "rxOnly", in.rxOnly());
        required(issues, "containsMetal", in.containsMetal());
        required(issues, "visha", in.visha());
        required(issues, "externalOnly", in.externalOnly());
        code(issues, "boughtUnit", in.boughtUnit(), units);
        code(issues, "baseUnit", in.baseUnit(), units);
        code(issues, "dispensedUnit", in.dispensedUnit(), units);

        // A unit means the same number of base units wherever the item uses it, and the base unit means one.
        boolean boughtIsBase = in.boughtUnit() != null && in.boughtUnit().equals(in.baseUnit());
        BigDecimal bought = in.boughtFactor() == null && boughtIsBase ? BigDecimal.ONE : in.boughtFactor();
        if (number(issues, "boughtFactor", bought, QUANTITY_SCALE, QUANTITY_LIMIT)) {
            if (bought.compareTo(BigDecimal.ONE) < 0 || bought.compareTo(maxConversion) > 0
                    || boughtIsBase && bought.compareTo(BigDecimal.ONE) != 0) {
                issues.add(FieldIssue.of("boughtFactor", "conversionRange"));
            }
        }
        BigDecimal dispensed = in.dispensedFactor();
        BigDecimal implied = in.dispensedUnit() == null ? null
            : in.dispensedUnit().equals(in.baseUnit()) ? BigDecimal.ONE
            : in.dispensedUnit().equals(in.boughtUnit()) ? bought : null;
        if (dispensed == null) {
            dispensed = implied;
        }
        if (number(issues, "dispensedFactor", dispensed, QUANTITY_SCALE, QUANTITY_LIMIT)
                && (dispensed.signum() <= 0 || implied != null && dispensed.compareTo(implied) != 0)) {
            issues.add(FieldIssue.of("dispensedFactor", "conversionRange"));
        }

        boolean costOk = number(issues, "costPrice", in.costPrice(), COST_SCALE, COST_LIMIT);
        if (costOk && in.costPrice().signum() <= 0) {
            issues.add(FieldIssue.of("costPrice", "Positive"));
        }
        if (number(issues, "salePrice", in.salePrice(), PRICE_SCALE, PRICE_LIMIT) && costOk
                && in.salePrice().compareTo(in.costPrice()) < 0) {
            issues.add(FieldIssue.of("salePrice", "priceBelowCost"));
        }
        if (number(issues, "reorderLevel", in.reorderLevel(), QUANTITY_SCALE, QUANTITY_LIMIT)
                && in.reorderLevel().signum() < 0) {
            issues.add(FieldIssue.of("reorderLevel", "PositiveOrZero"));
        }
        return new Result(new ItemData(nameEn, nameSi, nameTa, sanskrit, in.formCode(), in.rxOnly(),
            in.containsMetal(), in.visha(), in.externalOnly(), in.boughtUnit(), bought, in.baseUnit(),
            in.dispensedUnit(), dispensed, in.costPrice(), in.salePrice(), in.reorderLevel()), issues);
    }

    /** Trimmed with single spaces, or null when empty. Zero-width joiners (Sinhala) are not spaces and stay. */
    static String tidy(String value) {
        if (value == null) {
            return null;
        }
        // Stripped after: strip() alone leaves a non-breaking space, which would then become an end space.
        String tidy = value.replaceAll("[\\s\\p{Z}]+", " ").strip();
        return tidy.isEmpty() ? null : tidy;
    }

    private static void maxLength(List<FieldIssue> issues, String field, String value) {
        if (value != null && value.length() > NAME_MAX) {
            issues.add(FieldIssue.of(field, "Size"));
        }
    }

    private static void required(List<FieldIssue> issues, String field, Object value) {
        if (value == null) {
            issues.add(FieldIssue.of(field, "NotNull"));
        }
    }

    private static void code(List<FieldIssue> issues, String field, String value, Set<String> allowed) {
        if (value == null || value.isBlank()) {
            issues.add(FieldIssue.of(field, "NotBlank"));
        } else if (!allowed.contains(value)) {
            issues.add(FieldIssue.of(field, "UnknownCode"));
        }
    }

    /** True when the number is present and fits its column; range rules are only checked then. */
    private static boolean number(List<FieldIssue> issues, String field, BigDecimal value, int scale, BigDecimal limit) {
        if (value == null) {
            issues.add(FieldIssue.of(field, "NotNull"));
            return false;
        }
        // The raw scale matters too: zero written as 0e-999999999 is more than the database accepts.
        if (value.abs().compareTo(limit) >= 0 || value.stripTrailingZeros().scale() > scale
                || Math.abs((long) value.scale()) > MAX_WRITTEN_SCALE) {
            issues.add(FieldIssue.of(field, "Digits"));
            return false;
        }
        return true;
    }
}
