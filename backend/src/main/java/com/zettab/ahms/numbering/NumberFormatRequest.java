package com.zettab.ahms.numbering;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of the format edit and preview calls. The pattern rules are checked by {@link NumberFormat}. */
public record NumberFormatRequest(@NotBlank @Size(max = NumberFormat.MAX_LENGTH) String format) {
}
