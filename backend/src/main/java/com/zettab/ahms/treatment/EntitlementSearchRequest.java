package com.zettab.ahms.treatment;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * @param pid   a full patient number, or null for every patient
 * @param state null for every state
 */
public record EntitlementSearchRequest(@Size(max = 60) @Pattern(regexp = "[^\\x00]*") String pid,
        EntitlementState state, Integer page, Integer size) {
}
