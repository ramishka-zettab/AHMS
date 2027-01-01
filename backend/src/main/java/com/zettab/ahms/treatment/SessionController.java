package com.zettab.ahms.treatment;


import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.ScopeViolationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Booking therapy sessions (AHMS-65), and the therapist's own list and record (AHMS-69). */
@RestController
@RequestMapping("/api/v1/treatment/sessions")
public class SessionController {

    private static final String MANAGE = "treatment.plan.manage";

    private final SessionService service;
    private final SessionRecordService records;

    SessionController(SessionService service, SessionRecordService records) {
        this.service = service;
        this.records = records;
    }

    /** Every session of a day, with the rooms and therapists to book on. */
    @GetMapping
    @PreAuthorize("hasPermission(null, 'treatment.plan.manage')")
    public ScheduleDay day(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.day(date);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasPermission(null, 'treatment.plan.manage')")
    public SessionView book(@Valid @RequestBody BookSessionRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.book(body, principal.userId());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasPermission(null, 'treatment.plan.manage')")
    public SessionView cancel(@PathVariable long id, @Valid @RequestBody SessionReasonRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.cancel(id, body.reasonCode(), principal.userId());
    }

    @PostMapping("/{id}/no-show")
    @PreAuthorize("hasPermission(null, 'treatment.plan.manage')")
    public SessionView noShow(@PathVariable long id, @Valid @RequestBody SessionReasonRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        requireFull(principal);
        return service.noShow(id, body.reasonCode(), principal.userId());
    }

    /** The therapist is always the signed-in user: no therapist id is read from the request. */
    @GetMapping("/mine")
    @PreAuthorize("hasPermission(null, 'therapy.session.record')")
    public List<MySession> mine(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.mine(date, principal.userId(), request.getRemoteAddr());
    }

    /** Starts a session of the signed-in therapist (AHMS-69). */
    @PostMapping("/{id}/start")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasPermission(null, 'therapy.session.record')")
    public void start(@PathVariable long id, @Valid @RequestBody StartSessionRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        records.start(id, body, principal.userId(), request.getRemoteAddr());
    }

    /** Ends it as done, partly done or skipped. A session that did not start can only be skipped. */
    @PostMapping("/{id}/end")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasPermission(null, 'therapy.session.record')")
    public void end(@PathVariable long id, @Valid @RequestBody EndSessionRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        records.end(id, body, principal.userId(), request.getRemoteAddr());
    }

    private static void requireFull(AhmsPrincipal principal) {
        if (principal.isLimited(MANAGE)) {
            throw new ScopeViolationException(MANAGE);
        }
    }
}
