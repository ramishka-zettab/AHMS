package com.zettab.ahms.treatment;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * How a session ended.
 *
 * @param reasonCode from {@code session_skip_reason}; needed unless it was done in full
 * @param from the state the therapist saw, not counting a start still unsent on their computer; without
 *     {@code IN_PROGRESS} they cannot skip a session that another therapist started
 */
public record EndSessionRequest(@NotNull Outcome outcome, @Size(max = 49) String reasonCode, SessionStatus from) {

    /** The names are those of {@link SessionStatus}. */
    public enum Outcome {
        DONE, PARTIAL, SKIPPED
    }
}
