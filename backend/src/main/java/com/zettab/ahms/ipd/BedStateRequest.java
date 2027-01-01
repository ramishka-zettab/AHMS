package com.zettab.ahms.ipd;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * A change of a bed's state.
 *
 * @param from what the person saw; the change is refused when the bed is no longer so
 */
public record BedStateRequest(@NotNull BedState from, @NotNull BedState to,
        @Size(max = 200) @Pattern(regexp = "[^\\x00]*") String reason) {

    public BedStateRequest {
        reason = reason == null || reason.isBlank() ? null : reason.strip();
    }
}
