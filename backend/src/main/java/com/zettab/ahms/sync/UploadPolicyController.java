package com.zettab.ahms.sync;

import com.zettab.ahms.security.PublicEndpoint;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What a computer needs to warn its user that changes are not uploaded (AHMS-31). No permission key on purpose: every
 * user who works offline needs it, and it holds one number. The security chain still refuses anonymous callers.
 */
@RestController
@RequestMapping("/api/v1/sync")
@PublicEndpoint
public class UploadPolicyController {

    /** {@code warnAfterHours} is the setting {@code offline.upload_warning}. */
    public record UploadPolicy(int warnAfterHours) {
    }

    private final SettingsService settings;

    UploadPolicyController(SettingsService settings) {
        this.settings = settings;
    }

    @GetMapping("/upload-policy")
    public UploadPolicy policy() {
        return new UploadPolicy(settings.integer(SettingKeys.OFFLINE_UPLOAD_WARNING).orElseThrow(
            () -> new IllegalStateException("Setting is not set: " + SettingKeys.OFFLINE_UPLOAD_WARNING)));
    }
}
