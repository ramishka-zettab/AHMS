package com.zettab.ahms.settings;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Body of the batch save: all entries are saved, or none. */
public record SettingChangesRequest(@NotNull @Size(min = 1, max = 100) List<@NotNull @Valid SettingChange> changes) {
}
