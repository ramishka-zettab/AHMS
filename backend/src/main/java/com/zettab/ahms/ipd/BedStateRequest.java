package com.zettab.ahms.ipd;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * A change of a bed's state.
 *
 * @param from what the person saw; the change is refused when the bed is no longer so
 * @param seen the mark of that state. For a change that follows another one not sent yet: the {@code mark} of that one
 * @param mark names the new state; the same change sent again carries the same one. Null lets the server choose
 */
public record BedStateRequest(@NotNull BedState from, @NotNull BedState to,
        @Size(max = 200) @Pattern(regexp = "[^\\x00]*") String reason, @NotNull UUID seen, UUID mark) {

    public BedStateRequest {
        reason = reason == null || reason.isBlank() ? null : reason.strip();
    }
}
