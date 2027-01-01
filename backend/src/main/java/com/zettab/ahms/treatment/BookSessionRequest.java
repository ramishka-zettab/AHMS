package com.zettab.ahms.treatment;


import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;

/**
 * @param pid        a full patient number, in the body so that it stays out of URLs and logs
 * @param planLineId the line of the patient's plan this session follows, or null for a single session
 * @param time       one of the slot times of the settings
 */
public record BookSessionRequest(@NotBlank @Size(max = 60) @Pattern(regexp = "[^\\x00]*") String pid,
        @NotNull Long therapyId, Long planLineId, @NotNull Long roomId,
        @NotEmpty @Size(max = 4) Set<@NotNull Long> therapistIds, @NotNull LocalDate date, @NotNull LocalTime time) {
}
