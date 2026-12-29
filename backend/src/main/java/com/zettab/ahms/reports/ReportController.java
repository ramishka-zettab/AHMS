package com.zettab.ahms.reports;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.paging.PageQuery;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reports (AHMS-146). {@code report.view} opens the area; each report then needs its own key, checked by the service.
 * An export is a POST because it writes to the print log.
 */
@RestController
@RequestMapping("/api/v1/reports")
@PreAuthorize("hasPermission(null, 'report.view')")
public class ReportController {

    private final ReportService service;

    ReportController(ReportService service) {
        this.service = service;
    }

    @GetMapping
    public List<ReportSummaryView> list(@RequestParam(required = false) String lang,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.list(principal, lang);
    }

    @GetMapping("/{code}")
    public ReportView view(@PathVariable String code, @RequestParam(required = false) String lang,
            @RequestParam(required = false) String range,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.view(code, principal, lang, range, from, to, PageQuery.of(page, size), request.getRemoteAddr());
    }

    @PostMapping("/{code}/exports")
    public ResponseEntity<byte[]> export(@PathVariable String code, @Valid @RequestBody ReportExportRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        ReportFile file = service.export(code, principal, body, request.getRemoteAddr());
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_TYPE, file.contentType())
            .header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(file.name()).build().toString())
            .cacheControl(CacheControl.noStore())
            .body(file.content());
    }
}
