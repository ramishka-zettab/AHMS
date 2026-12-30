package com.zettab.ahms.patient.duplicate;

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

/**
 * The review queue of possible duplicate patients. Needs {@code duplicate.review}. No route here changes, merges or
 * deletes a patient record.
 */
@RestController
@RequestMapping("/api/v1/patients/duplicates")
@PreAuthorize("hasPermission(null, 'duplicate.review')")
public class DuplicateReviewController {

    private final DuplicateReviewService service;

    DuplicateReviewController(DuplicateReviewService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<DuplicateFlagView> list(@RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.list(status, PageQuery.of(page, size), principal.userId(), request.getRemoteAddr());
    }

    @GetMapping("/{id}")
    public DuplicateFlagView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        return service.get(id, principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/{id}/not-duplicate")
    public DuplicateFlagView notDuplicate(@PathVariable long id, @Valid @RequestBody NotDuplicateRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.markNotDuplicate(id, body.reason(), principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/{id}/confirm")
    public DuplicateFlagView confirm(@PathVariable long id, @Valid @RequestBody ConfirmDuplicateRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.confirm(id, body.primaryPatientId(), principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/{id}/undo")
    public DuplicateFlagView undo(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        return service.undo(id, principal.userId(), request.getRemoteAddr());
    }
}
