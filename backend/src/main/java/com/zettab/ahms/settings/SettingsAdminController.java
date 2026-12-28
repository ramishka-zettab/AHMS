package com.zettab.ahms.settings;

import com.zettab.ahms.security.AhmsPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The settings screen: every setting, save a batch, and a setting's history. Needs {@code settings.edit}. */
@RestController
@RequestMapping("/api/v1/admin/settings")
@PreAuthorize("hasPermission(null, 'settings.edit')")
public class SettingsAdminController {

    private final SettingsAdminService service;

    SettingsAdminController(SettingsAdminService service) {
        this.service = service;
    }

    @GetMapping
    public List<SettingView> list() {
        return service.list();
    }

    @PutMapping
    public List<SettingView> change(@Valid @RequestBody SettingChangesRequest body,
            @AuthenticationPrincipal AhmsPrincipal principal, HttpServletRequest request) {
        return service.change(body.changes(), principal.userId(), request.getRemoteAddr());
    }

    @GetMapping("/{key}/history")
    public List<SettingHistoryEntry> history(@PathVariable String key) {
        return service.history(key);
    }
}
