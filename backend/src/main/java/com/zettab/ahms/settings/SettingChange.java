package com.zettab.ahms.settings;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** One new value. The value itself is checked against the setting's own type and bounds by the service. */
public record SettingChange(@NotBlank @Size(max = 80) String key, String value, @NotNull Long lockVersion) {
}
