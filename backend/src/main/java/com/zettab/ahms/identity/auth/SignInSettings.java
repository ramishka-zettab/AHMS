package com.zettab.ahms.identity.auth;

import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/** The sign-in rules an admin may change, read at the moment they are needed. */
@Component
class SignInSettings {

    private static final String MFA_ALL = "ALL";
    private static final String MFA_ADMIN_CASHIER = "ADMIN_CASHIER";
    private static final Set<String> ADMIN_CASHIER_ROLES = Set.of("ADMIN", "CASHIER");

    private final SettingsService settings;

    SignInSettings(SettingsService settings) {
        this.settings = settings;
    }

    Duration idleTimeout() {
        return Duration.ofMinutes(required(SettingKeys.SECURITY_IDLE_TIMEOUT));
    }

    /** How long after sign-in a session ends, however much it is used (AHMS-290). */
    Duration sessionMaxLength() {
        return Duration.ofHours(required(SettingKeys.SECURITY_SESSION_MAX_LENGTH));
    }

    Duration accessTokenLifetime() {
        return Duration.ofMinutes(required(SettingKeys.SECURITY_ACCESS_TOKEN_LIFETIME));
    }

    Duration resetLinkValidity() {
        return Duration.ofMinutes(required(SettingKeys.SECURITY_RESET_LINK_VALIDITY));
    }

    int passwordMinLength() {
        return required(SettingKeys.SECURITY_PASSWORD_MIN_LENGTH);
    }

    /** Empty until the hospital sets it: then nobody is locked out. */
    Optional<Integer> lockoutAttempts() {
        return settings.integer(SettingKeys.SECURITY_LOCKOUT_ATTEMPTS);
    }

    /** Whether the two-step policy covers a user with these roles. Unset means it covers nobody. */
    boolean mfaApplies(Set<String> roleCodes) {
        String policy = settings.text(SettingKeys.SECURITY_MFA).orElse(null);
        return MFA_ALL.equals(policy)
            || MFA_ADMIN_CASHIER.equals(policy) && roleCodes.stream().anyMatch(ADMIN_CASHIER_ROLES::contains);
    }

    private int required(String key) {
        return settings.integer(key).orElseThrow(() -> new IllegalStateException("Setting is not set: " + key));
    }
}
