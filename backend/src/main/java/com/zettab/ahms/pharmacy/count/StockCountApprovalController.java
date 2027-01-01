package com.zettab.ahms.pharmacy.count;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.StoreViewLog;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Counts above tolerance, of any location the approver can see. */
@RestController
@RequestMapping("/api/v1/stock-counts")
@PreAuthorize("hasPermission(null, 'stock.count.approve')")
class StockCountApprovalController {

    private static final String VIEW = "counts";

    private final StockCountService counts;
    private final StoreViewLog views;

    StockCountApprovalController(StockCountService counts, StoreViewLog views) {
        this.counts = counts;
        this.views = views;
    }

    @GetMapping
    PageResult<StockCountView> awaiting(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        PageResult<StockCountView> found = counts.awaiting(PageQuery.of(page, size), principal);
        views.viewed(principal, List.of("S1", "S2"), VIEW, request.getRemoteAddr());
        return found;
    }

    @GetMapping("/{id}")
    StockCountView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        StockCountView found = counts.review(id, principal);
        views.viewed(principal, List.of(found.location()), VIEW, request.getRemoteAddr());
        return found;
    }

    @PostMapping("/{id}/approve")
    StockCountView approve(@PathVariable long id, @Valid @RequestBody StockCountRequests.Version body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return counts.approve(id, body.lockVersion(), principal, request.getRemoteAddr());
    }

    @PostMapping("/{id}/reject")
    StockCountView reject(@PathVariable long id, @Valid @RequestBody StockCountRequests.Version body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return counts.reject(id, body.lockVersion(), principal, request.getRemoteAddr());
    }
}
