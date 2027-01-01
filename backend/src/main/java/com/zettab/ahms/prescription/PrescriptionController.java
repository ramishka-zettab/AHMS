package com.zettab.ahms.prescription;

import com.zettab.ahms.patient.document.DocumentLink;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Paper prescriptions typed and checked by the pharmacist (AHMS-116). A limited grant is refused everywhere: no rule
 * says what it would see.
 */
@RestController
@RequestMapping("/api/v1/prescriptions")
public class PrescriptionController {

    static final String ENTER = "prescription.enter";
    static final String VERIFY = "prescription.verify";
    static final String DISPENSE = "pharmacy.dispense";

    private final PrescriptionService service;
    private final PrescriptionPhotoService photos;

    PrescriptionController(PrescriptionService service, PrescriptionPhotoService photos) {
        this.service = service;
        this.photos = photos;
    }

    @GetMapping("/entry-data")
    @PreAuthorize("hasPermission(null, 'prescription.enter')")
    public EntryData entryData(@AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal, ENTER);
        return service.entryData();
    }

    @PostMapping("/visit-lookup")
    @PreAuthorize("hasPermission(null, 'prescription.enter')")
    public VisitLookup visitLookup(@Valid @RequestBody VisitLookupRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal, ENTER);
        return service.lookup(body.pid(), principal.userId(), request.getRemoteAddr());
    }

    /** The service also needs a full {@code prescription.verify}: what is saved is already checked. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasPermission(null, 'prescription.enter')")
    public Saved enter(@Valid @RequestBody PrescriptionRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.enter(body, principal, request.getRemoteAddr());
    }

    @GetMapping("/queue")
    @PreAuthorize("hasPermission(null, 'pharmacy.dispense')")
    public PageResult<QueuedPrescription> queue(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal, DISPENSE);
        return service.queue(PageQuery.of(page, size));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasPermission(null, 'pharmacy.dispense')")
    public PrescriptionView view(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        requireFull(principal, DISPENSE);
        return service.view(id, principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/{id}/entered-in-error")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasPermission(null, 'prescription.verify')")
    public void enteredInError(@PathVariable long id, @Valid @RequestBody ErrorRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal, VERIFY);
        service.enteredInError(id, body.reason(), principal.userId(), request.getRemoteAddr());
    }

    @PostMapping(path = "/{id}/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasPermission(null, 'prescription.enter')")
    public void addPhoto(@PathVariable long id, @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) throws IOException {
        requireFull(principal, ENTER);
        photos.add(id, file.getBytes(), principal.userId(), request.getRemoteAddr());
    }

    /** A POST because it writes an audit row. */
    @PostMapping("/{id}/photo/link")
    @PreAuthorize("hasPermission(null, 'pharmacy.dispense')")
    public ResponseEntity<DocumentLink> photoLink(@PathVariable long id,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal, DISPENSE);
        DocumentLink link = photos.link(id, principal.userId(), request.getRemoteAddr());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(link);
    }

    static void requireFull(AhmsPrincipal principal, String key) {
        if (!principal.holds(key) || principal.isLimited(key)) {
            throw new ScopeViolationException("prescriptions need a full " + key + " grant");
        }
    }
}
