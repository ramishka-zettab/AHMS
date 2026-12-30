package com.zettab.ahms.patient.document;

import com.zettab.ahms.patient.PatientRecordController;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.shared.paging.PageQuery;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * A patient's documents (AHMS-63). Each action needs its own document key and a full {@code patient.view}. Nothing
 * deletes or replaces a document.
 */
@RestController
@RequestMapping("/api/v1/patients/{id}/documents")
@PreAuthorize("hasPermission(null, 'patient.document.view')")
public class PatientDocumentController {

    private static final String VIEW = "patient.document.view";
    private static final String UPLOAD = "patient.document.upload";

    private final PatientDocumentService service;

    PatientDocumentController(PatientDocumentService service) {
        this.service = service;
    }

    @GetMapping
    public PatientDocumentList list(@PathVariable long id, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        require(principal, VIEW);
        return service.list(id, PageQuery.of(page, size), principal.userId(), request.getRemoteAddr());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasPermission(null, 'patient.document.upload')")
    public PatientDocumentView upload(@PathVariable long id, @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) throws IOException {
        require(principal, UPLOAD);
        return service.upload(id, file.getOriginalFilename(), file.getBytes(), principal.userId(),
            request.getRemoteAddr());
    }

    /** A POST because it writes an audit row. */
    @PostMapping("/{documentId}/link")
    public ResponseEntity<DocumentLink> link(@PathVariable long id, @PathVariable long documentId,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        require(principal, VIEW);
        DocumentLink link = service.link(id, documentId, principal.userId(), request.getRemoteAddr());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(link);
    }

    private static void require(AhmsPrincipal principal, String key) {
        PatientRecordController.requireAllPatients(principal);
        if (principal.isLimited(key)) {
            throw new ScopeViolationException("patient documents need a full " + key + " grant");
        }
    }
}
