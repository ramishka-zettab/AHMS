package com.zettab.ahms.treatment;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Packages sold to patients (AHMS-53). A limited {@code package.sell} sees the list and sells nothing; cancelling
 * reverses a charge, so it has a key of its own.
 */
@RestController
@RequestMapping("/api/v1/treatment/entitlements")
public class EntitlementController {

    private static final String SELL = "package.sell";
    private static final String CANCEL = "package.cancel";

    private final EntitlementService service;

    EntitlementController(EntitlementService service) {
        this.service = service;
    }

    /** A POST, so that a patient number stays out of the URL. */
    @PostMapping("/search")
    @PreAuthorize("hasPermission(null, 'package.sell')")
    public PageResult<EntitlementView> search(@Valid @RequestBody EntitlementSearchRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.search(body, PageQuery.of(body.page(), body.size()), principal.userId(),
            request.getRemoteAddr());
    }

    @PostMapping("/lookup")
    @PreAuthorize("hasPermission(null, 'package.sell')")
    public SaleOffer lookup(@Valid @RequestBody SaleLookupRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal, SELL);
        return service.offer(body.pid(), principal.userId(), request.getRemoteAddr());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasPermission(null, 'package.sell')")
    public EntitlementView sell(@Valid @RequestBody SaleRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal, SELL);
        return service.sellAtVisit(body, principal.userId());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasPermission(null, 'package.cancel')")
    public EntitlementView cancel(@PathVariable long id, @Valid @RequestBody CancelPackageRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal, CANCEL);
        return service.cancel(id, body.reason(), principal.userId());
    }

    private static void requireFull(AhmsPrincipal principal, String key) {
        if (principal.isLimited(key)) {
            throw new ScopeViolationException(key);
        }
    }
}
