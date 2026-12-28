package com.zettab.ahms.settings;

import java.time.Instant;

/**
 * One change of a setting. {@code oldValue} is the value in force before; {@code newValue} is the value changed to,
 * proposed, approved or rejected. {@code changedBy} is a user id.
 */
public record SettingHistoryEntry(String action, String oldValue, String newValue, long changedBy, Instant changedAt) {
}
