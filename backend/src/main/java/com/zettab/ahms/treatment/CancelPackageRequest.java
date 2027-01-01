package com.zettab.ahms.treatment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CancelPackageRequest(
        @NotBlank @Size(max = 500) @Pattern(regexp = "[^\\x00]*") String reason) {

    public CancelPackageRequest {
        // Before validation: @NotBlank alone lets a reason of Unicode spaces through.
        reason = reason == null ? null : reason.strip();
    }
}
