package com.zettab.ahms.pharmacy.count;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.StoreViewLog;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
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

/** Counts of the Head Office store. */
@RestController
@RequestMapping("/api/v1/stores/store1/counts")
@PreAuthorize("hasPermission(null, 'store1.count')")
class Store1CountController {

    private static final String LOCATION = "S1";
    private static final String KEY = "store1.count";

    private final StockCountService counts;
    private final StoreViewLog views;

    Store1CountController(StockCountService counts, StoreViewLog views) {
        this.counts = counts;
        this.views = views;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    StockCountView start(@Valid @RequestBody StockCountRequests.Start body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return counts.start(LOCATION, KEY, body.blind(), principal, request.getRemoteAddr());
    }

    @GetMapping
    PageResult<StockCountView> list(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        PageResult<StockCountView> found = counts.list(LOCATION, KEY, PageQuery.of(page, size), principal);
        viewed(principal, request);
        return found;
    }

    @GetMapping("/{id}")
    StockCountView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        StockCountView found = counts.get(LOCATION, KEY, id, principal);
        viewed(principal, request);
        return found;
    }

    private void viewed(AhmsPrincipal principal, HttpServletRequest request) {
        views.viewed(principal, List.of(LOCATION), "counts", request.getRemoteAddr());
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
