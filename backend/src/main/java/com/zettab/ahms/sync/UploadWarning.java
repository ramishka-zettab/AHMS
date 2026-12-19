package com.zettab.ahms.sync;

import java.time.Duration;
import java.time.Instant;

/** How long a computer has been silent: the admin device list shows a warning, then an alert. */
public enum UploadWarning {
    NONE,
    WARNING,
    ALERT;

    /**
     * @param lastActivity the last upload, or the registration time when it never uploaded
     * @param warnAfter    silence that starts a warning (4 hours by default)
     * @param alertAfter   silence that starts an alert (24 hours by default)
     */
    public static UploadWarning of(Instant lastActivity, Instant now, Duration warnAfter, Duration alertAfter) {
        Duration silent = Duration.between(lastActivity, now);
        if (silent.compareTo(alertAfter) >= 0) {
            return ALERT;
        }
        return silent.compareTo(warnAfter) >= 0 ? WARNING : NONE;
    }
}
