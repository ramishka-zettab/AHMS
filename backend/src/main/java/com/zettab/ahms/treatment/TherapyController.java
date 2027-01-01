package com.zettab.ahms.treatment;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import jakarta.servlet.http.HttpServletRequest;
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

/** The therapy catalogue screen (AHMS-48). The admin sets it (Q26), so every call needs a full {@code settings.edit}. */
@RestController
@RequestMapping("/api/v1/treatment/therapies")
@PreAuthorize("hasPermission(null, 'settings.edit')")
public class TherapyController {

    private static final String KEY = "settings.edit";

    private final TherapyService service;

    TherapyController(TherapyService service) {
        this.service = service;
    }

    @GetMapping
    public List<TherapyView> list(@AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TherapyView create(@Valid @RequestBody TherapyRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal);
        return service.create(body, principal.userId(), request.getRemoteAddr());
    }

    @PutMapping("/{id}")
    public TherapyView change(@PathVariable long id, @Valid @RequestBody TherapyRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        requireFull(principal);
        return service.change(id, body, principal.userId(), request.getRemoteAddr());
    }

    private static void requireFull(AhmsPrincipal principal) {
        if (!principal.holds(KEY) || principal.isLimited(KEY)) {
            throw new ScopeViolationException("the therapy catalogue needs a full " + KEY + " grant");
        }
    }
}
