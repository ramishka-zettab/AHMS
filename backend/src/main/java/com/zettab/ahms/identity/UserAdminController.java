package com.zettab.ahms.identity;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Staff accounts (AHMS-137). Needs {@code user.manage}; anything about someone who manages roles needs more. */
@RestController
@RequestMapping("/api/v1/admin/users")
@PreAuthorize("hasPermission(null, 'user.manage')")
public class UserAdminController {

    private final UserAdminService service;

    UserAdminController(UserAdminService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<UserView> list(@RequestParam(required = false) Long role,
            @RequestParam(required = false) String status, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.list(role, status, PageQuery.of(page, size));
    }

    @GetMapping("/summary")
    public UserSummaryView summary() {
        return service.summary();
    }

    @GetMapping("/roles")
    public List<AssignableRoleView> roles() {
        return service.roles();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<InvitedUserView> add(@Valid @RequestBody NewUserRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return withLink(HttpStatus.CREATED, service.add(body, principal, request.getRemoteAddr()));
    }

    @PutMapping("/{id}/roles")
    public UserView changeRoles(@PathVariable long id, @Valid @RequestBody UserRolesRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.changeRoles(id, body, principal, request.getRemoteAddr());
    }

    @PostMapping("/{id}/disable")
    public UserView disable(@PathVariable long id, @Valid @RequestBody DisableUserRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.disable(id, body.reason(), principal, request.getRemoteAddr());
    }

    @PostMapping("/{id}/enable")
    public ResponseEntity<InvitedUserView> enable(@PathVariable long id,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return withLink(HttpStatus.OK, service.enable(id, principal, request.getRemoteAddr()));
    }

    private static ResponseEntity<InvitedUserView> withLink(HttpStatus status, InvitedUserView body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
