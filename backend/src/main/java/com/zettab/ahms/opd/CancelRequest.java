package com.zettab.ahms.opd;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code reasonCode} is an active item of the appointment_cancel_reason list. */
record CancelRequest(@NotBlank @Size(max = 49) String reasonCode) {
}
