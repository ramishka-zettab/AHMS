package com.zettab.ahms.treatment;


import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.identity.UserName;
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

/** Who is a therapist (AHMS-65), as doctor profiles are kept. Every call needs a full {@code user.manage}. */
@RestController
@RequestMapping("/api/v1/treatment/therapists")
@PreAuthorize("hasPermission(null, 'user.manage')")
public class TherapistController {

    private static final String KEY = "user.manage";

    private final TherapyResourceService service;

    TherapistController(TherapyResourceService service) {
        this.service = service;
    }

    @GetMapping
    public List<TherapistView> list(@AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.therapists();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TherapistView create(@Valid @RequestBody TherapistRequest body, @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.addTherapist(body, principal.userId());
    }

    @PutMapping("/{id}")
    public TherapistView change(@PathVariable long id, @Valid @RequestBody TherapistRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.changeTherapist(id, body, principal.userId());
    }

    /** Accounts that can still be given a profile. */
    @GetMapping("/users")
    public List<UserName> users(@AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.usersWithoutProfile();
    }

    private static void requireFull(AhmsPrincipal principal) {
        if (principal.isLimited(KEY)) {
            throw new ScopeViolationException(KEY);
        }
    }
}
