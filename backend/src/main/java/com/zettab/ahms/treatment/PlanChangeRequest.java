package com.zettab.ahms.treatment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/** @param version the version being changed, which must still be the newest */
public record PlanChangeRequest(@NotNull Integer version, @NotNull @Valid PlanDetails plan) {
}
