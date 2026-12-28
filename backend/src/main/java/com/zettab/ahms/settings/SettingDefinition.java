package com.zettab.ahms.settings;

import java.math.BigDecimal;
import java.util.List;

/** What a setting row says a value must be. {@code min}, {@code max} and {@code unit} may be null. */
record SettingDefinition(String key, SettingType type, BigDecimal min, BigDecimal max, String unit,
        List<String> choices) {
}
