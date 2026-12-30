package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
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

    Store1StockController(Store1StockService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<Store1ItemView> items(@RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        if (q != null && q.length() > SEARCH_MAX) {
            throw new InvalidInputException(List.of(FieldIssue.of("q", "Size")));
        }
        return service.items(q, PageQuery.of(page, size), principal);
    }

    @GetMapping("/{itemId}/lots")
    public ItemLotsView lots(@PathVariable long itemId, @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.lots(itemId, principal);
    }
}
