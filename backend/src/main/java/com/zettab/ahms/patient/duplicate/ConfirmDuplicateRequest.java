package com.zettab.ahms.patient.duplicate;

import jakarta.validation.constraints.NotNull;

/** Body of "confirm duplicate": which of the two patients is the primary record. */
public record ConfirmDuplicateRequest(@NotNull Long primaryPatientId) {
}
