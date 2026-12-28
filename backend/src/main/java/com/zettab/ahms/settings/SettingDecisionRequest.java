package com.zettab.ahms.settings;

import jakarta.validation.constraints.NotNull;

/** Body of approve and reject: the version of the row the clinician was looking at. */
public record SettingDecisionRequest(@NotNull Long lockVersion) {
}
