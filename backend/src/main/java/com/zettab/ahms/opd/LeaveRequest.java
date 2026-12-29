package com.zettab.ahms.opd;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/** Leave from one day to another, both included. */
public record LeaveRequest(@NotNull LocalDate from, @NotNull LocalDate to,
        @NotBlank @Size(max = 500) @Pattern(regexp = WalkInRequest.STORABLE) String reason) {
}
