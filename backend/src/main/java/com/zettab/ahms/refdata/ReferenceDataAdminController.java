package com.zettab.ahms.refdata;

import com.zettab.ahms.security.AhmsPrincipal;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Admin screen API: see every list with its deactivated items, add an item, rename, reorder, deactivate. There is
 * deliberately no delete: other tables store item codes. Needs {@code settings.edit}.
 */
@RestController
@RequestMapping("/api/v1/admin/reference-data")
@PreAuthorize("hasPermission(null, 'settings.edit')")
public class ReferenceDataAdminController {

    private final ReferenceDataService service;

    ReferenceDataAdminController(ReferenceDataService service) {
        this.service = service;
    }

    @GetMapping
    public RefSnapshot all() {
        return service.snapshot();
    }

    @GetMapping("/{key}")
    public RefList one(@PathVariable String key) {
        return service.find(key).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PostMapping("/{key}/items")
    @ResponseStatus(HttpStatus.CREATED)
    public RefItem add(@PathVariable String key, @Valid @RequestBody NewRefItem body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.addItem(key, body, principal.userId(), request.getRemoteAddr());
    }

    @PutMapping("/{key}/items/{code}")
    public RefItem change(@PathVariable String key, @PathVariable String code, @Valid @RequestBody RefItemChange body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.updateItem(key, code, body, principal.userId(), request.getRemoteAddr());
    }
}
