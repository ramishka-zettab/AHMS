package com.zettab.ahms.identity;

import com.zettab.ahms.security.AhmsPrincipal;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Role builder (AHMS-141). Whoever holds {@code role.manage} can grant any permission, to their own role too. */
@RestController
@RequestMapping("/api/v1/admin/roles")
@PreAuthorize("hasPermission(null, 'role.manage')")
public class RoleAdminController {

    private final RoleService service;

    RoleAdminController(RoleService service) {
        this.service = service;
    }

    @GetMapping
    public List<RoleView> list() {
        return service.list();
    }

    @GetMapping("/permissions")
    public List<PermissionView> permissions() {
        return service.permissions();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RoleView create(@Valid @RequestBody RoleRequest body, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        return service.create(body, principal.userId(), request.getRemoteAddr());
    }

    @PutMapping("/{id}")
    public RoleView update(@PathVariable long id, @Valid @RequestBody RoleRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.update(id, body, principal.userId(), request.getRemoteAddr());
    }
}
