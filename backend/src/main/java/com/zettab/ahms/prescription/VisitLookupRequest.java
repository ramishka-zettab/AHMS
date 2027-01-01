package com.zettab.ahms.prescription;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A full patient number, sent in the body so that it stays out of URLs and logs. */
public record VisitLookupRequest(@NotBlank @Size(max = 60) @Pattern(regexp = "[^\\x00]*") String pid) {
}
