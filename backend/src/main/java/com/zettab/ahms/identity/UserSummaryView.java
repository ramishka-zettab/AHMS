package com.zettab.ahms.identity;

/** The counts above the user list. {@code twoStepPercent} is of the active users. */
public record UserSummaryView(long active, long total, long disabled, long admins, int twoStepPercent) {
}
