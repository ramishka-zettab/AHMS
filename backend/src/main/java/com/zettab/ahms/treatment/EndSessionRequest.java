package com.zettab.ahms.treatment;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * How a session ended.
 *
 * @param reasonCode from {@code session_skip_reason}; needed unless it was done in full
 * @param from the state the therapist saw; without {@code IN_PROGRESS} a running session is not skipped
 */
public record EndSessionRequest(@NotNull Outcome outcome, @Size(max = 49) String reasonCode, SessionStatus from) {

    /** The names are those of {@link SessionStatus}. */
    public enum Outcome {
        DONE, PARTIAL, SKIPPED
    }
}
