package com.zettab.ahms.opd;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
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

/** The appointment calendar (AHMS-96). Checking a booked patient in is the queue's endpoint. */
@RestController
@RequestMapping("/api/v1/opd/appointments")
@PreAuthorize("hasPermission(null, 'appointment.manage')")
public class AppointmentController {

    private final AppointmentService service;

    AppointmentController(AppointmentService service) {
        this.service = service;
    }

    @GetMapping("/calendar")
    public CalendarView calendar(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "DAY") AppointmentService.Span view,
            @RequestParam(required = false) Long doctorId) {
        return service.calendar(date, view, doctorId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BookedAppointment book(@Valid @RequestBody BookingRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return service.book(body, principal.userId());
    }

    @PutMapping("/{id}/time")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reschedule(@PathVariable long id, @Valid @RequestBody RescheduleRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        service.reschedule(id, body, principal.userId());
    }

    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable long id, @Valid @RequestBody CancelRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        service.cancel(id, body, principal.userId());
    }

    @PostMapping("/{id}/no-show")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void noShow(@PathVariable long id, @AuthenticationPrincipal AhmsPrincipal principal) {
        service.noShow(id, principal.userId());
    }
}
