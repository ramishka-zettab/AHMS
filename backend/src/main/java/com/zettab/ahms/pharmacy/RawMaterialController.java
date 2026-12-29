package com.zettab.ahms.pharmacy;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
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

/** Raw materials of the manufacturing store (AHMS-21). Store 2 scope is checked in the service. */
@RestController
@RequestMapping("/api/v1/pharmacy/raw-materials")
public class RawMaterialController {

    private final RawMaterialService service;
    private final RawMaterialImportService imports;

    RawMaterialController(RawMaterialService service, RawMaterialImportService imports) {
        this.service = service;
        this.imports = imports;
    }

    @GetMapping
    @PreAuthorize("hasPermission(null, 'store2.view')")
    public PageResult<RawMaterialView> list(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.list(PageQuery.of(page, size), principal);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasPermission(null, 'store2.view')")
    public RawMaterialView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.get(id, principal);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasPermission(null, 'store2.receive')")
    public RawMaterialView create(@Valid @RequestBody RawMaterialRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.create(body, principal, request.getRemoteAddr());
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasPermission(null, 'store2.receive')")
    public RawMaterialView change(@PathVariable long id, @Valid @RequestBody RawMaterialRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.change(id, body, principal, request.getRemoteAddr());
    }

    /** A dry run unless {@code dryRun=false} is sent, so nothing is written by accident. */
    @PostMapping(path = "/import", consumes = "text/csv")
    @PreAuthorize("hasPermission(null, 'store2.receive')")
    public RawMaterialImportReport importCsv(@RequestParam(defaultValue = "true") boolean dryRun,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) throws IOException {
        // Read here, after the permission check, and never more than one byte past the limit.
        byte[] file = request.getInputStream().readNBytes(RawMaterialImportService.MAX_BYTES + 1);
        return imports.run(file, dryRun, principal, request.getRemoteAddr());
    }
}
