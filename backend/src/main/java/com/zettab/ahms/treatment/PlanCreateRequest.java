package com.zettab.ahms.treatment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * @param pid        a full patient number, in the body so that it stays out of URLs and logs
 * @param requestKey made by the screen once per new plan, so a double click makes one plan
 */
public record PlanCreateRequest(@NotBlank @Size(max = 60) @Pattern(regexp = "[^\\x00]*") String pid,
        @NotBlank @Size(max = 100) @Pattern(regexp = "[^\\x00]*") String requestKey,
        @NotNull @Valid PlanDetails plan) {
}
