package com.zettab.ahms.settings;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * One setting as the screens see it. Values are text; a missing one is null. {@code pendingByMe} is sent only by the
 * clinical approval API: true when the caller proposed the waiting value and so cannot approve it.
 */
public record SettingView(
    String key,
    String group,
    String type,
    String value,
    String unit,
    BigDecimal min,
    BigDecimal max,
    List<String> choices,
    Labels labels,
    boolean requiresClinicalApproval,
    String pendingValue,
    Instant pendingAt,
    Instant updatedAt,
    long lockVersion,
    @JsonInclude(JsonInclude.Include.NON_NULL) Boolean pendingByMe) {

    public record Labels(String en, String si, String ta) {
    }
}
