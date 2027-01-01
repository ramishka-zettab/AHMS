package com.zettab.ahms.reports;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditRecord;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.audit.PrintLogEntry;
import com.zettab.ahms.audit.PrintLogService;
import com.zettab.ahms.reports.ReportExportRequest.Output;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.MissingPermissionException;
import com.zettab.ahms.shared.csv.CsvWriter;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs reports for a signed-in user (AHMS-146). Every view is audited; every export and print is audited and written
 * to the print log before the file is handed out, so a file that cannot be logged is never sent.
 */
@Service
public class ReportService {

    private static final String ENTITY = "report";
    private static final String VIEWED = "REPORT_VIEWED";
    private static final String EXPORTED = "REPORT_EXPORTED";
    private static final String PRINTED = "REPORT_PRINTED";
    private static final String UTF8_MARK = "\uFEFF";   // lets Excel read Sinhala and Tamil

    private final Map<String, ReportDefinition> reports;
    private final ReportRunner runner;
    private final ReportPdf pdf;
    private final AuditService audit;
    private final PrintLogService printLog;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final int maxRows;

    ReportService(List<ReportDefinition> definitions, ReportRunner runner, ReportPdf pdf, AuditService audit,
            PrintLogService printLog, TransactionTemplate transactions, Clock clock,
            @Value("${ahms.reports.max-rows}") int maxRows) {
        this.reports = definitions.stream()
            .collect(Collectors.toMap(ReportDefinition::code, Function.identity()));
        this.runner = runner;
        this.pdf = pdf;
        this.audit = audit;
        this.printLog = printLog;
        this.transactions = transactions;
        this.clock = clock;
        this.maxRows = maxRows;
    }

    /** The reports this user may run. */
    public List<ReportSummaryView> list(AhmsPrincipal principal, String lang) {
        ReportText text = ReportText.of(ReportLanguage.of(lang));
        return reports.values().stream()
            .filter(report -> report.scope().opens(principal))
            .sorted(Comparator.comparing(ReportDefinition::code))
            .map(report -> new ReportSummaryView(report.code(), title(report, text), report.snapshot()))
            .toList();
    }

    public ReportView view(String code, AhmsPrincipal principal, String lang, String range, LocalDate from,
            LocalDate to, PageQuery page, String ip) {
        ReportDefinition report = open(code, principal);
        ReportText text = ReportText.of(ReportLanguage.of(lang));
        ReportPeriod period = period(report, range, from, to);
        long total = runner.count(report, principal, period);
        List<List<String>> rows = runner
            .rows(report, principal, period, text, page.size(), (long) page.page() * page.size())
            .stream().map(row -> formatted(row, text)).toList();
        audit.record(event(VIEWED, report, principal, ip, text, period, rows.size(), null));
        List<ReportView.Column> columns = report.columns().stream()
            .map(c -> new ReportView.Column(c.key(), text.label("column." + c.key()),
                c.type() == ReportColumn.Type.NUMBER))
            .toList();
        return new ReportView(code, title(report, text), period.from(), period.to(), columns,
            PageResult.of(rows, page, total));
    }

    ReportFile export(String code, AhmsPrincipal principal, ReportExportRequest request, String ip) {
        return export(code, principal, request.output().name(), request.lang(), request.range(), request.from(),
            request.to(), ip);
    }

    ReportFile export(String code, AhmsPrincipal principal, String output, String lang, String range,
            LocalDate from, LocalDate to, String ip) {
        ReportDefinition report = open(code, principal);
        ReportText text = ReportText.of(ReportLanguage.of(lang));
        ReportPeriod period = period(report, range, from, to);
        Output wanted = Output.valueOf(output);
        List<List<Object>> rows = runner.rows(report, principal, period, text, maxRows + 1, 0);
        if (rows.size() > maxRows) {
            throw new InvalidInputException(List.of(FieldIssue.of("range", "TooManyRows")));
        }
        boolean csv = wanted == Output.CSV;
        byte[] content = csv ? csv(report, text, rows) : pdf(report, text, period, rows);
        // Rendering is outside this transaction: the audit log holds a global lock until it commits.
        transactions.executeWithoutResult(status -> {
            AuditRecord recorded = audit.record(event(wanted == Output.PRINT ? PRINTED : EXPORTED, report, principal,
                ip, text, period, rows.size(), wanted));
            printLog.record(new PrintLogEntry(recorded.id(), principal.userId(), report.code(), wanted.name(),
                text.language().code(), period.from(), period.to(), rows.size()));
        });
        String name = report.code() + "_" + period.from() + "_" + period.to() + (csv ? ".csv" : ".pdf");
        return new ReportFile(name, csv ? "text/csv;charset=UTF-8" : "application/pdf", content);
    }

    /** A snapshot is of today, whatever period was asked for. */
    private ReportPeriod period(ReportDefinition report, String range, LocalDate from, LocalDate to) {
        if (!report.snapshot()) {
            return ReportPeriod.of(range, from, to, clock);
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), ReportPeriod.ZONE);
        return new ReportPeriod(today, today);
    }

    private ReportDefinition open(String code, AhmsPrincipal principal) {
        ReportDefinition report = reports.get(code);
        if (report == null) {
            throw new ReportNotFoundException();
        }
        if (!report.scope().opens(principal)) {
            throw new MissingPermissionException(report.scope().firstKey());
        }
        return report;
    }

    private static String title(ReportDefinition report, ReportText text) {
        return text.label("report." + report.code() + ".title");
    }

    private static List<String> formatted(List<Object> row, ReportText text) {
        return row.stream().map(text::format).toList();
    }

    private byte[] csv(ReportDefinition report, ReportText text, List<List<Object>> rows) {
        StringBuilder out = new StringBuilder(UTF8_MARK);
        CsvWriter.line(out, report.columns().stream().map(c -> text.label("column." + c.key())).toList());
        for (List<Object> row : rows) {
            // Numbers stay numbers for the spreadsheet; everything else is the same text as on screen.
            CsvWriter.line(out, row.stream().map(v -> v instanceof BigDecimal ? v : text.format(v)).toList());
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private byte[] pdf(ReportDefinition report, ReportText text, ReportPeriod period, List<List<Object>> rows) {
        List<List<String>> cells = new ArrayList<>(rows.size());
        rows.forEach(row -> cells.add(formatted(row, text)));
        return pdf.render(report.template(), text, report.columns(), title(report, text),
            report.snapshot() ? text.label("header.asOf") + " " + period.to()
                : text.label("header.period") + ": " + period.from() + " – " + period.to(),
            text.label("header.generated") + ": " + text.format(clock.instant()), cells);
    }

    /** Codes, dates and counts only. */
    private static AuditEvent event(String action, ReportDefinition report, AhmsPrincipal principal, String ip,
            ReportText text, ReportPeriod period, int rows, Output output) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("language", text.language().code());
        details.put("from", period.from().toString());
        details.put("to", period.to().toString());
        details.put("rows", Integer.toString(rows));
        details.put("stores", report.scope().locations(principal).stream().map(String::valueOf)
            .collect(Collectors.joining(",")));
        if (output != null) {
            details.put("output", output.name());
        }
        return new AuditEvent(principal.userId(), null, ip, action, ENTITY, report.code(), null, null, details);
    }
}
