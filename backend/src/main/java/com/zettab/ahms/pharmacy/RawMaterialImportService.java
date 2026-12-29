package com.zettab.ahms.pharmacy;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.csv.Csv;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Imports the raw materials of the current stock book from a CSV file (AHMS-21). The import only adds: a code already
 * in the system is rejected. All rows are written or none.
 */
@Service
public class RawMaterialImportService {

    static final List<String> COLUMNS = List.of("code", "name_en", "name_si", "kind", "base_unit", "bought_unit",
        "bundle_weight_g", "piece_weight_g", "reorder_level", "contains_metal", "visha", "external_only");
    static final int MAX_BYTES = 1_000_000;
    private static final int MAX_ROWS = 2000;

    private final RawMaterialService materials;
    private final Validator validator;

    RawMaterialImportService(RawMaterialService materials, Validator validator) {
        this.materials = materials;
        this.validator = validator;
    }

    @Transactional
    public RawMaterialImportReport run(byte[] file, boolean dryRun, AhmsPrincipal principal, String ip) {
        materials.requireWrite(principal);
        List<List<String>> lines = read(file);
        List<RawMaterialImportReport.Row> report = new ArrayList<>();
        List<RawMaterialRequest> accepted = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        for (int i = 1; i < lines.size(); i++) {
            List<String> cells = lines.get(i);
            if (cells.stream().allMatch(String::isBlank)) {
                continue;
            }
            List<FieldIssue> issues = new ArrayList<>();
            String code = cells.get(0).strip().replace("\u0000", "");
            if (cells.size() != COLUMNS.size()) {
                issues.add(FieldIssue.of("row", "ColumnCount"));
            } else {
                RawMaterialRequest request = request(cells, issues);
                check(request, issues);
                if (!code.isEmpty() && !codes.add(code)) {
                    issues.add(FieldIssue.of("code", "Duplicate"));
                } else if (issues.stream().noneMatch(issue -> issue.field().equals("code")) && materials.codeTaken(code)) {
                    issues.add(FieldIssue.of("code", "AlreadyExists"));
                }
                if (issues.isEmpty()) {
                    accepted.add(request);
                }
            }
            report.add(new RawMaterialImportReport.Row(i + 1, code, List.copyOf(issues)));
        }
        int rejected = report.size() - accepted.size();
        int imported = 0;
        if (!dryRun && rejected == 0) {
            accepted.forEach(request -> materials.insert(request, principal.userId(), ip));
            imported = accepted.size();
        }
        return new RawMaterialImportReport(dryRun, accepted.size(), rejected, imported, report);
    }

    private void check(RawMaterialRequest request, List<FieldIssue> issues) {
        for (ConstraintViolation<RawMaterialRequest> violation : validator.validate(request)) {
            String field = violation.getPropertyPath().toString();
            // A value that could not be read is already reported; do not also call it missing.
            if (issues.stream().noneMatch(issue -> issue.field().equals(field))) {
                issues.add(FieldIssue.of(field, violation.getConstraintDescriptor().getAnnotation().annotationType()
                    .getSimpleName()));
            }
        }
        materials.problems(request, null).forEach(issues::add);
    }

    private static RawMaterialRequest request(List<String> cells, List<FieldIssue> issues) {
        return new RawMaterialRequest(cells.get(0).strip(), cells.get(1).strip(), cells.get(2).strip(),
            upper(cells.get(3)), upper(cells.get(4)), upper(cells.get(5)),
            number(cells.get(6), "bundleWeight", issues), number(cells.get(7), "pieceWeight", issues),
            number(cells.get(8), "reorderLevel", issues), flag(cells.get(9), "containsMetal", issues),
            flag(cells.get(10), "visha", issues), flag(cells.get(11), "externalOnly", issues), true, null);
    }

    private static List<List<String>> read(byte[] file) {
        if (file == null || file.length == 0) {
            throw invalid("NotBlank");
        }
        if (file.length > MAX_BYTES) {
            throw invalid("Size");
        }
        List<List<String>> lines;
        try {
            // Strict, so a file saved in another encoding is refused instead of storing broken Sinhala names.
            lines = Csv.parse(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file)).toString());
        } catch (CharacterCodingException e) {
            throw invalid("Encoding");
        } catch (IllegalArgumentException e) {
            throw invalid("Csv");
        }
        if (lines.isEmpty() || !lines.get(0).stream().map(h -> h.strip().toLowerCase(Locale.ROOT)).toList()
                .equals(COLUMNS)) {
            throw invalid("Header");
        }
        if (lines.size() > MAX_ROWS + 1) {
            throw invalid("Size");
        }
        return lines;
    }

    private static InvalidInputException invalid(String code) {
        return new InvalidInputException(List.of(FieldIssue.of("file", code)));
    }

    private static String upper(String cell) {
        return cell.strip().toUpperCase(Locale.ROOT);
    }

    private static BigDecimal number(String cell, String field, List<FieldIssue> issues) {
        if (cell.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(cell.strip());
        } catch (NumberFormatException e) {
            issues.add(FieldIssue.of(field, "Number"));
            return null;
        }
    }

    private static Boolean flag(String cell, String field, List<FieldIssue> issues) {
        String value = cell.strip().toLowerCase(Locale.ROOT);
        if (value.equals("yes") || value.equals("true")) {
            return true;
        }
        if (value.equals("no") || value.equals("false")) {
            return false;
        }
        issues.add(FieldIssue.of(field, value.isEmpty() ? "NotNull" : "Boolean"));
        return null;
    }
}
