package com.zettab.ahms.opd;

import com.zettab.ahms.identity.UserName;
import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Who is a doctor (AHMS-93). Needs {@code user.manage}. */
@RestController
@RequestMapping("/api/v1/opd/doctor-profiles")
@PreAuthorize("hasPermission(null, 'user.manage')")
public class DoctorProfileController {

    private final DoctorProfileService service;

    DoctorProfileController(DoctorProfileService service) {
        this.service = service;
    }

    @GetMapping
    public List<DoctorProfileView> list() {
        return service.list();
    }

    /** Accounts that can still be given a profile. */
    @GetMapping("/users")
    public List<UserName> users() {
        return service.usersWithoutProfile();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DoctorProfileView create(@Valid @RequestBody DoctorProfileRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.create(body, principal.userId());
    }

    @PutMapping("/{id}")
    public DoctorProfileView update(@PathVariable long id, @Valid @RequestBody DoctorProfileRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.update(id, body, principal.userId());
    }
}
