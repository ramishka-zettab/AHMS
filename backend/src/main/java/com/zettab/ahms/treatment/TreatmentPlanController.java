package com.zettab.ahms.treatment;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Treatment plans typed from the doctor's paper (AHMS-61). Every call needs a full {@code treatment.plan.manage}. */
@RestController
@RequestMapping("/api/v1/treatment/plans")
@PreAuthorize("hasPermission(null, 'treatment.plan.manage')")
public class TreatmentPlanController {

    private static final String KEY = "treatment.plan.manage";

    private final TreatmentPlanService service;

    TreatmentPlanController(TreatmentPlanService service) {
        this.service = service;
    }

    /** A POST, so that the patient number stays out of the URL. */
    @PostMapping("/lookup")
    public PlanLookup lookup(@Valid @RequestBody PlanLookupRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal);
        return service.lookup(body.pid(), principal.userId(), request.getRemoteAddr());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PlanView create(@Valid @RequestBody PlanCreateRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.create(body, principal.userId());
    }

    @PutMapping("/{id}")
    public PlanView change(@PathVariable long id, @Valid @RequestBody PlanChangeRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.change(id, body, principal.userId());
    }

    private static void requireFull(AhmsPrincipal principal) {
        if (principal.isLimited(KEY)) {
            throw new ScopeViolationException(KEY);
        }
    }
}
