package com.zettab.ahms.identity.auth;

import com.zettab.ahms.security.AhmsAuthentication;
import com.zettab.ahms.security.SignedInEndpoint;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** What a signed-in user does to their own account. The account is always the caller's, never one named in the call. */
@RestController
@RequestMapping("/api/v1/account")
public class AccountController {

    private final AuthService auth;

    AccountController(AuthService auth) {
        this.auth = auth;
    }

    /** AHMS-258. The session making the call stays; the user's other sessions end. */
    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SignedInEndpoint
    public void changePassword(@Valid @RequestBody ChangePasswordRequest body, AhmsAuthentication caller,
            HttpServletRequest request) {
        auth.changePassword(Long.parseLong(caller.getName()),
            caller.getDetails() instanceof UUID session ? session : null,
            body.currentPassword(), body.newPassword(), request.getRemoteAddr());
    }
}
