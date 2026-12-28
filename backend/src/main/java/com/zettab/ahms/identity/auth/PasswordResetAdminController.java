package com.zettab.ahms.identity.auth;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Lets an admin make a one-time password reset link for a user (AHMS-123). Needs {@code user.manage}. */
@RestController
@RequestMapping("/api/v1/admin/users/{userId}/password-reset")
@PreAuthorize("hasPermission(null, 'user.manage')")
public class PasswordResetAdminController {

    private final PasswordResetService resets;

    PasswordResetAdminController(PasswordResetService resets) {
        this.resets = resets;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ResetLinkView> create(@PathVariable long userId,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        ResetLinkView link = resets.createLink(userId, principal.userId(), request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(link);
    }
}
