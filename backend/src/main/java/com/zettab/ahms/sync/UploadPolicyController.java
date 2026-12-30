package com.zettab.ahms.sync;

import com.zettab.ahms.security.PublicEndpoint;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What a computer needs to know about waiting changes: when to warn its user (AHMS-31), and when and with which public
 * key to make a copy for review (AHMS-273). No permission key on purpose: every user who works offline needs it, and it
 * holds two numbers and a public key. The security chain still refuses anonymous callers.
 */
@RestController
@RequestMapping("/api/v1/sync")
@PublicEndpoint
public class UploadPolicyController {

    /**
     * {@code warnAfterHours} is the setting {@code offline.upload_warning}, {@code reviewAfterHours} the setting
     * {@code offline.admin_alert}. {@code recoveryKey} is null when the server has none.
     */
    public record UploadPolicy(int warnAfterHours, int reviewAfterHours, RecoveryKeys.PublicKeyInfo recoveryKey) {
    }

    private final SettingsService settings;
    private final RecoveryKeys recoveryKeys;

    UploadPolicyController(SettingsService settings, RecoveryKeys recoveryKeys) {
        this.settings = settings;
        this.recoveryKeys = recoveryKeys;
    }

    @GetMapping("/upload-policy")
    public UploadPolicy policy() {
        return new UploadPolicy(hours(SettingKeys.OFFLINE_UPLOAD_WARNING), hours(SettingKeys.OFFLINE_ADMIN_ALERT),
            recoveryKeys.current().orElse(null));
    }

    private int hours(String key) {
        return settings.integer(key).orElseThrow(() -> new IllegalStateException("Setting is not set: " + key));
    }
}
