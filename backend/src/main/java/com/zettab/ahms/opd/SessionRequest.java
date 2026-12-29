package com.zettab.ahms.opd;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.LocalTime;

/** @param weekday 1 is Monday; times are the hospital's local time */
public record SessionRequest(@NotNull @Min(1) @Max(7) Integer weekday, @NotNull LocalTime start,
        @NotNull LocalTime end) {
}
