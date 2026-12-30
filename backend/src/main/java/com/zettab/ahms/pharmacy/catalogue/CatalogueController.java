package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

/**
 * The medicine catalogue. Hospital-wide master data with no stock quantities, so there is no store filter. What a
 * limited grant of the key may do is not defined, so it is refused.
 */
@RestController
@RequestMapping("/api/v1/pharmacy/items")
@PreAuthorize("hasPermission(null, 'catalogue.manage')")
public class CatalogueController {

    private final CatalogueService service;
    private final long maxFileBytes;

    CatalogueController(CatalogueService service, @Value("${ahms.catalogue.import.max-file-size}") DataSize maxFileSize) {
        this.service = service;
        this.maxFileBytes = maxFileSize.toBytes();
    }

    @GetMapping
    public PageResult<ItemView> list(@RequestParam(required = false) String form,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.list(form, PageQuery.of(page, size));
    }

    @GetMapping("/{id}")
    public ItemView get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ItemView create(@RequestBody ItemRequest body, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        requireFull(principal);
        return service.create(body, principal.userId(), request.getRemoteAddr());
    }

    @PutMapping("/{id}")
    public ItemView update(@PathVariable long id, @RequestBody ItemRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal);
        return service.update(id, body, principal.userId(), request.getRemoteAddr());
    }

    @PostMapping(path = "/import/check", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport check(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal) throws IOException {
        requireFull(principal);
        return service.check(bytes(file));
    }

    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport importFile(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) throws IOException {
        requireFull(principal);
        return service.importFile(bytes(file), principal.userId(), request.getRemoteAddr());
    }

    /** This import's own limit; the server-wide one is higher, for patient documents. */
    private byte[] bytes(MultipartFile file) throws IOException {
        if (file.getSize() > maxFileBytes) {
            throw new MaxUploadSizeExceededException(maxFileBytes);
        }
        return file.getBytes();
    }

    private static void requireFull(AhmsPrincipal principal) {
        if (principal.isLimited("catalogue.manage")) {
            throw new ScopeViolationException("the catalogue needs a full catalogue.manage grant");
        }
    }
}
