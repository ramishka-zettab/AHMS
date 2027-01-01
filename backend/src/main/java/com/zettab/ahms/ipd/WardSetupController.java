package com.zettab.ahms.ipd;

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

/** Wards, rooms and beds (AHMS-74). The admin sets them, so every call needs a full {@code settings.edit}. */
@RestController
@RequestMapping("/api/v1/ipd")
@PreAuthorize("hasPermission(null, 'settings.edit')")
public class WardSetupController {

    private static final String KEY = "settings.edit";

    private final WardSetupService service;

    WardSetupController(WardSetupService service) {
        this.service = service;
    }

    @GetMapping("/wards")
    public List<WardView> list(@AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.wards();
    }

    @PostMapping("/wards")
    @ResponseStatus(HttpStatus.CREATED)
    public Created addWard(@Valid @RequestBody WardRequest body, @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return new Created(service.addWard(body, principal.userId()));
    }

    @PutMapping("/wards/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeWard(@PathVariable long id, @Valid @RequestBody WardRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        service.changeWard(id, body, principal.userId());
    }

    @PostMapping("/wards/{id}/rooms")
    @ResponseStatus(HttpStatus.CREATED)
    public Created addRoom(@PathVariable long id, @Valid @RequestBody RoomRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return new Created(service.addRoom(id, body, principal.userId()));
    }

    @PutMapping("/rooms/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeRoom(@PathVariable long id, @Valid @RequestBody RoomRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        service.changeRoom(id, body, principal.userId());
    }

    @PostMapping("/rooms/{id}/beds")
    @ResponseStatus(HttpStatus.CREATED)
    public Created addBed(@PathVariable long id, @Valid @RequestBody BedRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return new Created(service.addBed(id, body, principal.userId()));
    }

    @PutMapping("/beds/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeBed(@PathVariable long id, @Valid @RequestBody BedRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        service.changeBed(id, body, principal.userId());
    }

    /** Blocks a bed or unblocks it, with a reason. */
    @PostMapping("/beds/{id}/state")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeBedState(@PathVariable long id, @Valid @RequestBody BedStateRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest http) {
        requireFull(principal);
        service.changeBedState(id, body, principal.userId(), http.getRemoteAddr());
    }

    private static void requireFull(AhmsPrincipal principal) {
        if (principal.isLimited(KEY)) {
            throw new ScopeViolationException(KEY);
        }
    }

    public record Created(long id) {
    }
}
