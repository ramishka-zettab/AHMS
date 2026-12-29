package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.util.Arrays;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stock ledger view, low-stock and expiry alerts of the pharmacy counter (AHMS-133). Read only. The location is fixed here, so
 * no request can reach a store's stock. Only a full {@code inventory.view} grant counts: the plan defines no
 * narrowing for a limited one.
 */
@RestController
@RequestMapping("/api/v1/pharmacy/stock")
@PreAuthorize("hasPermission(null, 'inventory.view')")
public class StockViewController {

    private static final String COUNTER = "PH";
    private static final String VIEW = "inventory.view";
    private static final int SEARCH_MAX = 200;

    private final StockViewService service;

    StockViewController(StockViewService service) {
        this.service = service;
    }

    /** Runs before every handler of this controller. */
    @ModelAttribute
    void requireFullGrant(@AuthenticationPrincipal AhmsPrincipal principal) {
        if (principal != null && principal.isLimited(VIEW)) {
            throw new ScopeViolationException("counter stock needs a full " + VIEW + " grant");
        }
    }

    @GetMapping("/items")
    public PageResult<StockItemView> items(@RequestParam(required = false) String q,
            @RequestParam(defaultValue = "false") boolean lowOnly, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        if (q != null && q.length() > SEARCH_MAX) {
            throw invalid("q", "Size");
        }
        return service.items(COUNTER, q, lowOnly, PageQuery.of(page, size));
    }

    @GetMapping("/items/{itemId}/ledger")
    public PageResult<LedgerEntryView> ledger(@PathVariable long itemId,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.ledger(COUNTER, itemId, PageQuery.of(page, size));
    }

    @GetMapping("/items/{itemId}/lots")
    public ItemLotsView lots(@PathVariable long itemId) {
        return service.lots(COUNTER, itemId);
    }

    @GetMapping("/lots")
    public PageResult<AlertLotView> alertLots(@RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        AlertStatus wanted = Arrays.stream(AlertStatus.values()).filter(s -> s.name().equals(status)).findFirst()
            .orElseThrow(() -> invalid("status", "Unknown"));
        return service.alertLots(COUNTER, wanted, PageQuery.of(page, size));
    }

    @GetMapping("/alerts")
    public StockAlertsView alerts() {
        return service.alerts(COUNTER);
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }
}
