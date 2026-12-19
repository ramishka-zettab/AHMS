package com.zettab.ahms.numbering;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin API for the number formats: list, change the format of a document type, preview a format. A format change
 * only affects numbers issued afterwards. There is no way to change a counter or a reset rule through the API.
 * Needs {@code settings.edit}.
 */
@RestController
@RequestMapping("/api/v1/admin/number-sequences")
@PreAuthorize("hasPermission(null, 'settings.edit')")
public class NumberSequenceAdminController {

    private final NumberSequenceService service;

    NumberSequenceAdminController(NumberSequenceService service) {
        this.service = service;
    }

    @GetMapping
    public List<NumberSequenceInfo> list() {
        return service.list();
    }

    @PutMapping("/{docType}")
    public NumberSequenceInfo changeFormat(@PathVariable String docType, @Valid @RequestBody NumberFormatRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.changeFormat(docType, body.format(), principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/{docType}/preview")
    public Map<String, String> preview(@PathVariable String docType, @Valid @RequestBody NumberFormatRequest body) {
        return Map.of("next", service.preview(docType, body.format()));
    }
}
