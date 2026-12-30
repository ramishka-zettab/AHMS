package com.zettab.ahms.patient;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.patient.duplicate.DuplicateMatch;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Registers a patient online and previews likely duplicates. Needs {@code patient.create}; the preview also needs a full
 * {@code patient.view}. The registration bodies have no {@code @Valid} and their records no annotations, because
 * {@link PatientRegistrationValidator} is the one rule source for this and the offline path.
 */
@RestController
@RequestMapping("/api/v1/patients")
@PreAuthorize("hasPermission(null, 'patient.create')")
public class PatientRegistrationController {

    private final PatientRegistrationService service;

    PatientRegistrationController(PatientRegistrationService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PatientRegistrationView register(@RequestBody RegisterPatientRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.register(body, principal.userId(), request.getRemoteAddr());
    }

    /**
     * Likely duplicates of an unsaved patient. POST, so that no personal data is put in a URL. The answer names other
     * patients, so it needs the same full view as search and profile.
     */
    @PostMapping("/duplicates/preview")
    public List<DuplicateMatch> previewDuplicates(@Valid @RequestBody DuplicatePreviewRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        PatientRecordController.requireAllPatients(principal);
        return service.previewDuplicates(body);
    }

    /** The notice the signer reads before a registration. */
    @GetMapping("/privacy-notice")
    public PrivacyNoticeView privacyNotice() {
        return service.currentNotice();
    }

    @PostMapping("/quick")
    @ResponseStatus(HttpStatus.CREATED)
    public PatientRegistrationView registerQuick(@RequestBody QuickRegisterPatientRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.registerQuick(body, principal.userId(), request.getRemoteAddr());
    }
}
