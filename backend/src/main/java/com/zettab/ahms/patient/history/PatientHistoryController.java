package com.zettab.ahms.patient.history;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.MissingPermissionException;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The view-only clinical history (hospital Q17: the doctor reads it and writes on paper). It needs a full
 * {@code consultation.view} grant and, because it shows the patient's record, a full {@code patient.view} grant. Of
 * the default roles only the doctor has both; a limited grant sees nothing until its narrowing rule exists.
 */
@RestController
@RequestMapping("/api/v1/patients/{id}/history")
@PreAuthorize("hasPermission(null, 'consultation.view')")
public class PatientHistoryController {

    private static final List<String> FULL_GRANTS = List.of("consultation.view", "patient.view");

    private final PatientHistoryService service;

    PatientHistoryController(PatientHistoryService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<HistoryEvent> history(@PathVariable long id,
            @RequestParam(name = "type", required = false) List<String> types,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        for (String key : FULL_GRANTS) {
            if (!principal.holds(key)) {
                throw new MissingPermissionException(key);
            }
            if (principal.isLimited(key)) {
                throw new ScopeViolationException("clinical history needs a full " + key + " grant");
            }
        }
        return service.history(id, parse(types), PageQuery.of(page, size), principal.userId(),
            request.getRemoteAddr());
    }

    private static Set<HistoryEventType> parse(List<String> types) {
        Set<HistoryEventType> parsed = EnumSet.noneOf(HistoryEventType.class);
        for (String type : types == null ? List.<String>of() : types) {
            try {
                parsed.add(HistoryEventType.valueOf(type));
            } catch (IllegalArgumentException e) {
                throw new InvalidInputException(List.of(FieldIssue.of("type", "Unknown")));
            }
        }
        return parsed;
    }
}
