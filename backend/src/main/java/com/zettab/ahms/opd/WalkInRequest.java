package com.zettab.ahms.opd;

import com.zettab.ahms.billing.PayerType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * @param visitType paying or non-paying, or null for the patient's default
 * @param reason    required when the type is not the patient's default
 * @param complaint the main complaint, optional
 */
public record WalkInRequest(@NotNull Long patientId, @NotNull Long doctorId, PayerType visitType,
        @Size(max = 500) @Pattern(regexp = WalkInRequest.STORABLE) String reason,
        @Size(max = 500) @Pattern(regexp = WalkInRequest.STORABLE) String complaint) {

    /** PostgreSQL cannot store a NUL character in text. */
    static final String STORABLE = "[^\\x00]*";
}
