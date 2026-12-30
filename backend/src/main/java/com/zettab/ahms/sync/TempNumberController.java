package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the patient banner needs to show "TMP-REC1-0001 → PID000123" until the printed documents are reissued.
 * Reading needs a full {@code patient.view}, like other patient reads; marking the documents as reissued needs {@code patient.create}.
 */
@RestController
@RequestMapping("/api/v1/sync/temp-numbers")
public class TempNumberController {

    private final TempNumbers tempNumbers;

    TempNumberController(TempNumbers tempNumbers) {
        this.tempNumbers = tempNumbers;
    }

    /** The temporary numbers of a permanent number that still wait for their documents to be reissued. */
    @GetMapping
    @PreAuthorize("hasPermission(null, 'patient.view')")
    public List<TempNumberMapping> pending(@RequestParam String permanentNumber,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        if (principal.isLimited("patient.view")) {
            throw new ScopeViolationException("patient records need a full patient.view grant");
        }
        return tempNumbers.pendingFor(permanentNumber);
    }

    @PostMapping("/{id}/reissued")
    @PreAuthorize("hasPermission(null, 'patient.create')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reissued(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        tempNumbers.markReissued(id, principal.userId(), request.getRemoteAddr());
    }
}
