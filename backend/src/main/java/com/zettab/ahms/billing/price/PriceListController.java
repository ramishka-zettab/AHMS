package com.zettab.ahms.billing.price;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The price list screen (AHMS-86). Prices are settings, so every call needs a full {@code settings.edit}. */
@RestController
@RequestMapping("/api/v1/billing")
@PreAuthorize("hasPermission(null, 'settings.edit')")
public class PriceListController {

    private static final String KEY = "settings.edit";

    public record Created(long id) {
    }

    private final PriceListService service;

    PriceListController(PriceListService service) {
        this.service = service;
    }

    @GetMapping("/price-items")
    public List<PriceItemView> items(@AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.items();
    }

    @PostMapping("/price-items")
    @ResponseStatus(HttpStatus.CREATED)
    public Created create(@Valid @RequestBody PriceItemRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal);
        return new Created(service.create(body, principal.userId(), request.getRemoteAddr()));
    }

    @GetMapping("/price-items/{id}/prices")
    public List<PriceVersionView> history(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.history(id);
    }

    @PostMapping("/price-items/{id}/prices")
    @ResponseStatus(HttpStatus.CREATED)
    public PriceVersionView propose(@PathVariable long id, @Valid @RequestBody PriceRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal);
        return service.propose(id, body, principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/prices/{versionId}/approve")
    public PriceVersionView approve(@PathVariable long versionId, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        requireFull(principal);
        return service.approve(versionId, principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/prices/{versionId}/reject")
    public PriceVersionView reject(@PathVariable long versionId, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        requireFull(principal);
        return service.reject(versionId, principal.userId(), request.getRemoteAddr());
    }

    private static void requireFull(AhmsPrincipal principal) {
        if (!principal.holds(KEY) || principal.isLimited(KEY)) {
            throw new ScopeViolationException("the price list needs a full " + KEY + " grant");
        }
    }
}
