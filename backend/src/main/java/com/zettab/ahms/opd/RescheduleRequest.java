package com.zettab.ahms.opd;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.time.LocalTime;

/** The slot an appointment moves to; the doctor may change too. */
record RescheduleRequest(@NotNull Long doctorId, @NotNull LocalDate date, @NotNull LocalTime time) {
}
