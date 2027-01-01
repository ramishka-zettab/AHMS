package com.zettab.ahms.treatment;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;
import org.hibernate.validator.constraints.Range;

/**
 * The checks and the blood pressure before a session. The ranges catch typing errors; the clinical window is a setting.
 *
 * @param preChecks codes of the list {@code session_pre_check} that were ticked
 */
public record StartSessionRequest(
        @NotNull @Range(min = 1, max = 300) Integer systolic,
        @NotNull @Range(min = 1, max = 300) Integer diastolic,
        @NotNull @Size(max = 100) Set<@NotNull @Size(max = 49) String> preChecks) {
}
