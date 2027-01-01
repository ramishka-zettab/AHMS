package com.zettab.ahms.pharmacy.dispense;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code reasonCode} is an active code of the list {@code prescription_send_back_reason}. */
public record SendBackRequest(@NotBlank @Size(max = 49) String reasonCode) {
}
