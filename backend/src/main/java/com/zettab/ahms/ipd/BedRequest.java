package com.zettab.ahms.ipd;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A bed of a room. */
public record BedRequest(@NotBlank @Size(max = 20) @Pattern(regexp = "[^\\x00]*") String bedNo,
        @NotNull Boolean active, Long version) {

    public BedRequest {
        bedNo = bedNo == null ? null : bedNo.strip();
    }
}
