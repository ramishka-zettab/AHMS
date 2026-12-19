package com.zettab.ahms.identity;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin API for the wards a user is assigned to, for the nurse data scope. Needs {@code user.manage}. A change
 * applies from the user's next sign-in.
 */
@RestController
@RequestMapping("/api/v1/admin/users/{userId}/wards")
@PreAuthorize("hasPermission(null, 'user.manage')")
public class UserWardAdminController {

    private final UserWardService service;

    UserWardAdminController(UserWardService service) {
        this.service = service;
    }

    @GetMapping
    public List<String> list(@PathVariable long userId) {
        return service.list(userId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public void add(@PathVariable long userId, @Valid @RequestBody NewUserWard body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        service.add(userId, body.wardCode(), principal.userId(), request.getRemoteAddr());
    }

    @DeleteMapping("/{wardCode}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable long userId,
            @PathVariable @Size(max = UserWardService.MAX_CODE_LENGTH) @Pattern(regexp = UserWardService.CODE_PATTERN) String wardCode,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        service.remove(userId, wardCode, principal.userId(), request.getRemoteAddr());
    }
}
