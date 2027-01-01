package com.zettab.ahms.pharmacy.count;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Counts of the pharmacy counter. */
@RestController
@RequestMapping("/api/v1/pharmacy/counts")
@PreAuthorize("hasPermission(null, 'inventory.adjust')")
class PharmacyCountController {

    private static final String LOCATION = "PH";
    private static final String KEY = "inventory.adjust";

    private final StockCountService counts;

    PharmacyCountController(StockCountService counts) {
        this.counts = counts;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    StockCountView start(@Valid @RequestBody StockCountRequests.Start body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return counts.start(LOCATION, KEY, body.blind(), principal, request.getRemoteAddr());
    }

    @GetMapping
    PageResult<StockCountView> list(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal) {
        return counts.list(LOCATION, KEY, PageQuery.of(page, size), principal);
    }

    @GetMapping("/{id}")
    StockCountView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal) {
        return counts.get(LOCATION, KEY, id, principal);
    }

    @PutMapping("/{id}/lines")
    StockCountView save(@PathVariable long id, @Valid @RequestBody StockCountRequests.Lines body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return counts.save(LOCATION, KEY, id, body, principal);
    }

    @PostMapping("/{id}/finish")
    StockCountView finish(@PathVariable long id, @Valid @RequestBody StockCountRequests.Version body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return counts.finish(LOCATION, KEY, id, body.lockVersion(), principal, request.getRemoteAddr());
    }

    @PostMapping("/{id}/cancel")
    StockCountView cancel(@PathVariable long id, @Valid @RequestBody StockCountRequests.Version body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return counts.cancel(LOCATION, KEY, id, body.lockVersion(), principal, request.getRemoteAddr());
    }
}
