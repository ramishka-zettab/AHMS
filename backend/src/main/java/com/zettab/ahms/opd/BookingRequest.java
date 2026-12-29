package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;

/** A new appointment. {@code visitType} null takes the patient's usual type; another type needs {@code typeReason}. */
record BookingRequest(@NotNull Long patientId, @NotNull Long doctorId, @NotNull LocalDate date,
        @NotNull LocalTime time, PayerType visitType, @Size(max = 500) String typeReason,
        @Size(max = 500) String reason) {
}
