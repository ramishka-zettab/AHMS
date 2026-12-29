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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Clashes to review. What each user sees of one is decided in {@link ConflictService}. */
@RestController
@RequestMapping("/api/v1/sync/conflicts")
@PreAuthorize("hasPermission(null, 'conflict.resolve')")
public class ConflictController {

    private final ConflictService service;

    ConflictController(ConflictService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ConflictView> list(@RequestParam(defaultValue = "OPEN") String status,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.list(status, PageQuery.of(page, size), principal);
    }

    @GetMapping("/{id}")
    public ConflictView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        return service.get(id, principal, request.getRemoteAddr());
    }

    @PostMapping("/{id}/resolve")
    public ConflictView resolve(@PathVariable long id, @RequestBody ConflictResolution body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.resolve(id, body, principal, request.getRemoteAddr());
    }
}
