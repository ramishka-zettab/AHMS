package com.zettab.ahms.pharmacy.count;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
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

    private final StockCountService counts;

    StockCountApprovalController(StockCountService counts) {
        this.counts = counts;
    }

    @GetMapping
    PageResult<StockCountView> awaiting(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal) {
        return counts.awaiting(PageQuery.of(page, size), principal);
    }

    @GetMapping("/{id}")
    StockCountView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal) {
        return counts.review(id, principal);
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
