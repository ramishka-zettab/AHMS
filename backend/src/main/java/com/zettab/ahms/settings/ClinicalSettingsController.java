package com.zettab.ahms.settings;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Clinical sign-off: the settings that need it, and approve or reject a waiting value. Needs
 * {@code settings.clinical.approve}; approving one's own proposal is refused by the service.
 */
@RestController
@RequestMapping("/api/v1/clinical-settings")
@PreAuthorize("hasPermission(null, 'settings.clinical.approve')")
public class ClinicalSettingsController {

    private final SettingsAdminService service;

    ClinicalSettingsController(SettingsAdminService service) {
        this.service = service;
    }

    @GetMapping
    public List<SettingView> list(@AuthenticationPrincipal AhmsPrincipal principal) {
        return service.clinical(principal.userId());
    }

    @PostMapping("/{key}/approve")
    public SettingView approve(@PathVariable String key, @Valid @RequestBody SettingDecisionRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.approve(key, body.lockVersion(), principal.userId(), request.getRemoteAddr());
    }

    @PostMapping("/{key}/reject")
    public SettingView reject(@PathVariable String key, @Valid @RequestBody SettingDecisionRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.reject(key, body.lockVersion(), principal.userId(), request.getRemoteAddr());
    }
}
