package com.zettab.ahms.opd;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Reception's walk-in check-in and today's visits. */
@RestController
@RequestMapping("/api/v1/opd")
@PreAuthorize("hasPermission(null, 'appointment.manage')")
public class WalkInController {

    private final WalkInService walkIns;

    WalkInController(WalkInService walkIns) {
        this.walkIns = walkIns;
    }

    @GetMapping("/doctors")
    public List<DoctorOnDuty> doctors() {
        return walkIns.doctors();
    }

    @PostMapping("/walk-ins")
    @ResponseStatus(HttpStatus.CREATED)
    public WalkInResult walkIn(@Valid @RequestBody WalkInRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal) {
        return walkIns.walkIn(body, principal.userId());
    }

    @GetMapping("/visits/today")
    public TodayVisits today() {
        return walkIns.today();
    }
}
