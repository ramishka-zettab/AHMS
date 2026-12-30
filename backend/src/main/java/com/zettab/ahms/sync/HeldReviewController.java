package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Held offline entries waiting for approval (AHMS-273). The further rules are in {@link HeldReviewService}. */
@RestController
@RequestMapping("/api/v1/sync/held")
@PreAuthorize("hasPermission(null, 'conflict.resolve')")
public class HeldReviewController {

    private final HeldReviewService service;

    HeldReviewController(HeldReviewService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<HeldView> list(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.list(PageQuery.of(page, size), principal);
    }

    @GetMapping("/{id}")
    public HeldDetailView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        return service.get(id, principal, request.getRemoteAddr());
    }

    @PostMapping("/{id}/approve")
    public HeldDecision approve(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        return service.approve(id, principal, request.getRemoteAddr());
    }

    @PostMapping("/{id}/refuse")
    public HeldDecision refuse(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        return service.refuse(id, principal, request.getRemoteAddr());
    }
}
