package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.StoreViewLog;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Head Office store stock view (AHMS-142). Read only; the store scope is checked in the service. */
@RestController
@RequestMapping("/api/v1/stores/store1/items")
@PreAuthorize("hasPermission(null, 'store1.view')")
public class Store1StockController {

    private static final int SEARCH_MAX = 200;

    private final Store1StockService service;
    private final StoreViewLog views;

    Store1StockController(Store1StockService service, StoreViewLog views) {
        this.service = service;
        this.views = views;
    }

    @GetMapping
    public PageResult<Store1ItemView> items(@RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        if (q != null && q.length() > SEARCH_MAX) {
            throw new InvalidInputException(List.of(FieldIssue.of("q", "Size")));
        }
        PageResult<Store1ItemView> found = service.items(q, PageQuery.of(page, size), principal);
        viewed(principal, "items", request);
        return found;
    }

    @GetMapping("/{itemId}/lots")
    public ItemLotsView lots(@PathVariable long itemId, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        ItemLotsView found = service.lots(itemId, principal);
        viewed(principal, "batches", request);
        return found;
    }

    private void viewed(AhmsPrincipal principal, String view, HttpServletRequest request) {
        views.viewed(principal, List.of(Store1StockService.STORE), view, request.getRemoteAddr());
    }
}
