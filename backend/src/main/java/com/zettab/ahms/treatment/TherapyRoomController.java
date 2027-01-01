package com.zettab.ahms.treatment;


import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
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

/** Therapy rooms (AHMS-65). The admin sets them, so every call needs a full {@code settings.edit}. */
@RestController
@RequestMapping("/api/v1/treatment/rooms")
@PreAuthorize("hasPermission(null, 'settings.edit')")
public class TherapyRoomController {

    private static final String KEY = "settings.edit";

    private final TherapyResourceService service;

    TherapyRoomController(TherapyResourceService service) {
        this.service = service;
    }

    @GetMapping
    public List<TherapyRoomView> list(@AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.rooms();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TherapyRoomView create(@Valid @RequestBody TherapyRoomRequest body, @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.addRoom(body, principal.userId());
    }

    @PutMapping("/{id}")
    public TherapyRoomView change(@PathVariable long id, @Valid @RequestBody TherapyRoomRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.changeRoom(id, body, principal.userId());
    }

    private static void requireFull(AhmsPrincipal principal) {
        if (principal.isLimited(KEY)) {
            throw new ScopeViolationException(KEY);
        }
    }
}
