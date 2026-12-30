package com.zettab.ahms.opd;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.MissingPermissionException;
import com.zettab.ahms.security.ScopeViolationException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The doctor's own queue (AHMS-139). The doctor is always the signed-in user's profile: no doctor id is read from the
 * request. It shows patient records, so it also needs a full {@code patient.view} grant.
 */
@RestController
@RequestMapping("/api/v1/opd/my-queue")
@PreAuthorize("hasPermission(null, 'queue.serve')")
public class MyQueueController {

    private static final String VIEW = "patient.view";

    private final QueueService queue;

    MyQueueController(QueueService queue) {
        this.queue = queue;
    }

    @GetMapping
    public MyQueue mine(@AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requirePatientView(principal);
        return queue.mine(principal.userId(), request.getRemoteAddr());
    }

    @GetMapping("/counts")
    public MyQueueCounts counts(@AuthenticationPrincipal AhmsPrincipal principal) {
        requirePatientView(principal);
        return queue.counts(principal.userId());
    }

    @PostMapping("/call-next")
    public MyQueue callNext(@RequestBody CallNextRequest body, @AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        requirePatientView(principal);
        return queue.callMine(body.currentTokenId(), principal.userId(), request.getRemoteAddr());
    }

    private static void requirePatientView(AhmsPrincipal principal) {
        if (!principal.holds(VIEW)) {
            throw new MissingPermissionException(VIEW);
        }
        if (principal.isLimited(VIEW)) {
            throw new ScopeViolationException("patient records need a full " + VIEW + " grant");
        }
    }
}
