package com.zettab.ahms.opd;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Doctors' weekly sessions, leave and free appointment slots (AHMS-93). */
@RestController
@RequestMapping("/api/v1/opd")
@PreAuthorize("hasPermission(null, 'appointment.manage')")
public class ScheduleController {

    private final ScheduleService service;

    ScheduleController(ScheduleService service) {
        this.service = service;
    }

    @GetMapping("/schedules/week")
    public WeekSchedule week() {
        return service.week();
    }

    @PostMapping("/doctors/{id}/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public SessionView addSession(@PathVariable long id, @Valid @RequestBody SessionRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.addSession(id, body, principal.userId());
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeSession(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal) {
        service.removeSession(id, principal.userId());
    }

    @PostMapping("/doctors/{id}/leave")
    @ResponseStatus(HttpStatus.CREATED)
    public LeaveResult addLeave(@PathVariable long id, @Valid @RequestBody LeaveRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.addLeave(id, body, principal.userId());
    }

    @DeleteMapping("/leave/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelLeave(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal) {
        service.cancelLeave(id, principal.userId());
    }

    @GetMapping("/doctors/{id}/slots")
    public List<LocalTime> slots(@PathVariable long id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.slots(id, date);
    }
}
