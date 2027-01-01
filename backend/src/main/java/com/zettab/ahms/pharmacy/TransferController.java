package com.zettab.ahms.pharmacy;

import com.zettab.ahms.security.AccessRefusals;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.security.StoreViewLog;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/stores/transfers")
class TransferController {

    private static final String VIEW = "transfers";

    private final TransferService transfers;
    private final StoreViewLog views;
    private final AccessRefusals refusals;

    TransferController(TransferService transfers, StoreViewLog views, AccessRefusals refusals) {
        this.transfers = transfers;
        this.views = views;
        this.refusals = refusals;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasPermission(null, 'transfer.request')")
    TransferView request(@Valid @RequestBody TransferRequests.Create body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return transfers.request(body, principal, request.getRemoteAddr());
    }

    @PostMapping("/{id}/issue")
    @PreAuthorize("hasPermission(null, 'transfer.issue')")
    TransferView issue(@PathVariable long id, @Valid @RequestBody TransferRequests.Issue body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return audited(request, () -> transfers.issue(id, body, principal, request.getRemoteAddr()));
    }

    @PostMapping("/{id}/receive")
    @PreAuthorize("hasPermission(null, 'transfer.receive')")
    TransferView receive(@PathVariable long id, @Valid @RequestBody TransferRequests.Receive body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return audited(request, () -> transfers.receive(id, body, principal, request.getRemoteAddr()));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasPermission(null, 'transfer.issue')")
    TransferView reject(@PathVariable long id, @Valid @RequestBody TransferRequests.Reject body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return audited(request, () -> transfers.reject(id, body, principal, request.getRemoteAddr()));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasPermission(null, 'transfer.request')")
    TransferView cancel(@PathVariable long id, @Valid @RequestBody TransferRequests.Cancel body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return audited(request, () -> transfers.cancel(id, body, principal, request.getRemoteAddr()));
    }

    // Reads use transfer.receive: everyone at either end holds it, and the data scope narrows the rows.
    @GetMapping
    @PreAuthorize("hasPermission(null, 'transfer.receive')")
    PageResult<TransferView> list(@RequestParam(required = false) TransferStatus status,
            @RequestParam(required = false) String from, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        PageResult<TransferView> found = transfers.list(status, from, PageQuery.of(page, size), principal);
        // An empty list is a view of the store all the same.
        views.viewed(principal, from == null ? TransferService.SENDERS : List.of(from), VIEW,
            request.getRemoteAddr());
        return found;
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasPermission(null, 'transfer.receive')")
    TransferView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        TransferView found = audited(request, () -> transfers.get(id, principal));
        views.viewed(principal, List.of(found.fromLocation()), VIEW, request.getRemoteAddr());
        return found;
    }

    /** A transfer hidden by scope still answers 404, and the try is recorded like any other refusal. */
    private <T> T audited(HttpServletRequest request, Supplier<T> call) {
        try {
            return call.get();
        } catch (HiddenTransferException hidden) {
            refusals.record(request, new ScopeViolationException("the transfer is outside the user's scope"));
            throw hidden;
        }
    }
}
