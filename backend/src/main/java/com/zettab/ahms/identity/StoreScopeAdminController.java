package com.zettab.ahms.identity;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Store access per user (AHMS-141). */
@RestController
@RequestMapping("/api/v1/admin/store-scope")
@PreAuthorize("hasPermission(null, 'user.scope.assign')")
public class StoreScopeAdminController {

    private final StoreScopeService service;

    StoreScopeAdminController(StoreScopeService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<UserScopeView> list(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.list(PageQuery.of(page, size));
    }

    @PatchMapping("/{userId}")
    public UserScopeView save(@PathVariable long userId, @Valid @RequestBody StoreScopeRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.save(userId, body, principal.userId(), request.getRemoteAddr());
    }
}
