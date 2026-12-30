package com.zettab.ahms.prescription;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Why a saved prescription was entered in error. */
public record ErrorRequest(@NotBlank @Size(max = 500) @Pattern(regexp = PrescriptionRequest.WRITTEN) String reason) {
}
