package com.zettab.ahms.identity.auth;

import com.zettab.ahms.security.PublicEndpoint;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sign-in, refresh, lock, sign-out and setting a password from a reset link (AHMS-123). Open to anonymous callers by
 * design, for POST only (see {@code SecurityConfig}): the password or token in the body is the credential. Tokens
 * travel in a body or header, never in a cookie or URL.
 */
@RestController
@RequestMapping("/api/v1/auth")
@PublicEndpoint
public class AuthController {

    private final AuthService auth;
    private final PasswordResetService resets;

    AuthController(AuthService auth, PasswordResetService resets) {
        this.auth = auth;
        this.resets = resets;
    }

    @PostMapping("/login")
    public ResponseEntity<SessionResponse> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        return noStore(auth.login(body.username(), body.password(), request.getRemoteAddr()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<SessionResponse> refresh(@RequestBody RefreshRequest body, HttpServletRequest request) {
        return noStore(auth.refresh(body.refreshToken(), request.getRemoteAddr()));
    }

    @PostMapping("/lock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void lock(@RequestBody LockRequest body) {
        auth.lock(body.refreshToken(), Boolean.TRUE.equals(body.waitingRoom()));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestBody RefreshRequest body, HttpServletRequest request) {
        auth.logout(body.refreshToken(), request.getRemoteAddr());
    }

    @PostMapping("/password-reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@Valid @RequestBody ResetPasswordRequest body, HttpServletRequest request) {
        resets.complete(body.token(), body.newPassword(), request.getRemoteAddr());
    }

    private static ResponseEntity<SessionResponse> noStore(SessionResponse session) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(session);
    }
}
