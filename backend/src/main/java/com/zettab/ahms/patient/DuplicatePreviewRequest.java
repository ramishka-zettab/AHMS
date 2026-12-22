package com.zettab.ahms.patient;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * What has been typed so far. Every field is optional. The bounds only keep the input safe to compare; the
 * registration rules are checked when the patient is saved.
 */
public record DuplicatePreviewRequest(
        @Size(max = 200) @Pattern(regexp = "[^\\x00]*") String firstName,
        @Size(max = 200) @Pattern(regexp = "[^\\x00]*") String lastName,
        LocalDate dateOfBirth,
        @Min(0) @Max(PatientRegistrationValidator.MAX_AGE_YEARS) Integer ageYears,
        @Size(max = 20) @Pattern(regexp = "[^\\x00]*") String mobile,
        @Size(max = 20) @Pattern(regexp = "[^\\x00]*") String nic) {
}
