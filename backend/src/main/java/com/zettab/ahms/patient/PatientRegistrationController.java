package com.zettab.ahms.patient;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Registers a patient online. Needs {@code patient.create}. There is no {@code @Valid}: the request records carry no
 * annotations, because {@link PatientRegistrationValidator} is the one rule source for this and the offline path.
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

    @PostMapping("/quick")
    @ResponseStatus(HttpStatus.CREATED)
    public PatientRegistrationView registerQuick(@RequestBody QuickRegisterPatientRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.registerQuick(body, principal.userId(), request.getRemoteAddr());
    }
}
