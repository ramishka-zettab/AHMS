package com.zettab.ahms.pharmacy.dispense;

import com.zettab.ahms.prescription.PrescriptionService;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.security.StoreAccess;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The counter's actions on a checked prescription (AHMS-121). Both need the full grant and the counter's stock. */
@RestController
@RequestMapping("/api/v1/prescriptions/{id}")
public class DispensingController {

    private static final String DISPENSE = "pharmacy.dispense";

    private final DispensingService dispensing;
    private final PrescriptionService prescriptions;

    DispensingController(DispensingService dispensing, PrescriptionService prescriptions) {
        this.dispensing = dispensing;
        this.prescriptions = prescriptions;
    }

    @PostMapping("/dispensings")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasPermission(null, 'pharmacy.dispense')")
    public DispensingView dispense(@PathVariable long id, @Valid @RequestBody DispenseRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireCounter(principal);
        return dispensing.dispense(id, body, principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/send-back")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasPermission(null, 'pharmacy.dispense')")
    public void sendBack(@PathVariable long id, @Valid @RequestBody SendBackRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireCounter(principal);
        prescriptions.sendBack(id, body.reasonCode(), principal.userId(), request.getRemoteAddr());
    }

    private static void requireCounter(AhmsPrincipal principal) {
        if (!principal.holds(DISPENSE) || principal.isLimited(DISPENSE)) {
            throw new ScopeViolationException("dispensing needs a full " + DISPENSE + " grant");
        }
        DataScope.of(principal).requireStore(DispensingService.COUNTER, StoreAccess.WRITE, DISPENSE);
    }
}
