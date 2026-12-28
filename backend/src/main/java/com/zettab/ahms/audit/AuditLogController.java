package com.zettab.ahms.audit;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Audit log viewer API: search, detail, CSV export and chain status.
 *
 * <p>Every endpoint needs the {@code audit.view} permission (AHMS-126). The controller still exists only when
 * {@code ahms.audit.viewer-api.enabled=true} (local and test profiles). Turning it on in staging or production is a
 * separate decision.
 */
@RestController
@RequestMapping("/api/v1/audit")
@ConditionalOnProperty(name = "ahms.audit.viewer-api.enabled", havingValue = "true")
@PreAuthorize("hasPermission(null, 'audit.view')")
public class AuditLogController {

    /** Actor recorded for an export when there is no signed-in principal. The security chain makes this unreachable. */
    static final String UNAUTHENTICATED_ACTOR = "unauthenticated";

    private static final String CSV_CONTENT_TYPE = "text/csv;charset=UTF-8";
    private static final String CSV_DISPOSITION = "attachment; filename=\"audit-log.csv\"";

    private final AuditLogQueryService queries;
    private final AuditChainVerifier verifier;

    AuditLogController(AuditLogQueryService queries, AuditChainVerifier verifier) {
        this.queries = queries;
        this.verifier = verifier;
    }

    @GetMapping("/events")
    public PageResult<AuditLogEntry> search(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return queries.search(new AuditLogFilter(userId, from, to, q), PageQuery.of(page, size));
    }

    @GetMapping("/events/{id}")
    public AuditLogEntry detail(@PathVariable long id) {
        // Thrown (not ResponseEntity.notFound()) so the 404 gets the standard ApiError body.
        return queries.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/events/export")
    public void export(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String q,
            @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        AuditLogFilter filter = new AuditLogFilter(userId, from, to, q);   // validates before anything is written
        response.setStatus(HttpStatus.OK.value());
        response.setContentType(CSV_CONTENT_TYPE);
        response.setHeader("Content-Disposition", CSV_DISPOSITION);
        queries.exportCsv(filter, principal == null ? UNAUTHENTICATED_ACTOR : principal.userId(), request.getRemoteAddr(), response.getWriter());
    }

    @GetMapping("/chain-status")
    public AuditChainResult chainStatus() {
        return verifier.verify();
    }
}
