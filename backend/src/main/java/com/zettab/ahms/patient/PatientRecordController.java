package com.zettab.ahms.patient;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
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
 * Finds patients, shows a profile and changes it. Reading needs a full {@code patient.view} grant: the plan does not
 * yet say what a limited grant may see, so a limited grant sees no patient (owner decision 2026-12-22). Changing also
 * needs {@code patient.create}. Every method checks the scope itself.
 */
@RestController
@RequestMapping("/api/v1/patients")
@PreAuthorize("hasPermission(null, 'patient.view')")
public class PatientRecordController {

    private static final String VIEW = "patient.view";

    private final PatientRecordService service;

    PatientRecordController(PatientRecordService service) {
        this.service = service;
    }

    @PostMapping("/search")
    public PageResult<PatientSummary> search(@Valid @RequestBody PatientSearchRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireAllPatients(principal);
        return service.search(body, PageQuery.of(body.page(), body.size()));
    }

    @GetMapping("/{id}")
    public PatientDetails get(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        requireAllPatients(principal);
        PatientDetails profile = service.get(id);
        service.recordView(profile, principal.userId(), request.getRemoteAddr());
        return profile;
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasPermission(null, 'patient.create')")
    public PatientDetails update(@PathVariable long id, @RequestBody PatientUpdateRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireAllPatients(principal);
        return service.update(id, body, principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/{id}/allergies/none-known")
    @PreAuthorize("hasPermission(null, 'patient.create')")
    public PatientDetails noKnownAllergies(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        requireAllPatients(principal);
        return service.noKnownAllergies(id, principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/{id}/allergies")
    @PreAuthorize("hasPermission(null, 'patient.create')")
    public PatientDetails recordAllergy(@PathVariable long id, @RequestBody AllergyInput body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireAllPatients(principal);
        return service.recordAllergy(id, body, principal.userId(), request.getRemoteAddr());
    }

    /** Also for the patient module's other endpoints, such as documents. */
    public static void requireAllPatients(AhmsPrincipal principal) {
        if (!principal.holds(VIEW) || principal.isLimited(VIEW)) {
            throw new ScopeViolationException("patient records need a full " + VIEW + " grant");
        }
    }
}
