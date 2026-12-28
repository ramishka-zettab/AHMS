package com.zettab.ahms.settings;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Checks a new value against its {@link SettingDefinition} and returns the one plain form that is stored. A refusal
 * names the setting key and a message key, never the value.
 */
final class SettingValue {

    /** The width of {@code core.setting.value}. */
    private static final int STORED_MAX = 1000;
    private static final int MONEY_DECIMALS = 2;
    private static final String MONEY_UNIT = "MONEY";
    private static final Pattern WHOLE = Pattern.compile("-?[0-9]+");
    private static final Pattern DECIMAL = Pattern.compile("-?[0-9]+(\\.[0-9]+)?");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern TIME = Pattern.compile("([01][0-9]|2[0-3]):[0-5][0-9]");

    private SettingValue() {
    }

    /** @throws InvalidInputException when the value is not acceptable */
    static String normalise(SettingDefinition definition, String raw) {
        if (definition.type() == SettingType.DOCUMENT) {
            throw refused(definition, "SettingNotEditable");
        }
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty()) {
            throw refused(definition, "NotBlank");
        }
        if (value.length() > STORED_MAX) {
            throw refused(definition, "Size");
        }
        if (value.indexOf('\0') >= 0) {
            throw refused(definition, null);
        }
        return switch (definition.type()) {
            case TEXT -> within(definition, value, value.length(), "Size");
            case EMAIL -> email(definition, value);
            case INTEGER -> number(definition, value, WHOLE);
            case DECIMAL -> number(definition, value, DECIMAL);
            case CHOICE -> choice(definition, value);
            case TIME_LIST -> times(definition, value);
            case DOCUMENT -> throw refused(definition, "SettingNotEditable");
        };
    }

    private static String email(SettingDefinition definition, String value) {
        within(definition, value, value.length(), "Size");
        if (!EMAIL.matcher(value).matches()) {
            throw refused(definition, "Email");
        }
        return value;
    }

    private static String number(SettingDefinition definition, String value, Pattern shape) {
        if (!shape.matcher(value).matches()) {
            throw refused(definition, "SettingNumber");
        }
        BigDecimal number = new BigDecimal(value).stripTrailingZeros();
        if (MONEY_UNIT.equals(definition.unit()) && number.scale() > MONEY_DECIMALS) {
            throw refused(definition, "SettingNumber");
        }
        return within(definition, number.toPlainString(), number, "Range");
    }

    private static String choice(SettingDefinition definition, String value) {
        if (!definition.choices().contains(value)) {
            throw refused(definition, "UnknownCode");
        }
        return value;
    }

    private static String times(SettingDefinition definition, String value) {
        List<String> times = new ArrayList<>();
        for (String part : value.split(",", -1)) {
            String time = part.strip();
            // HH:mm text sorts like the time it names.
            if (!TIME.matcher(time).matches() || (!times.isEmpty() && times.getLast().compareTo(time) >= 0)) {
                throw refused(definition, "SettingTimes");
            }
            times.add(time);
        }
        return within(definition, String.join(",", times), times.size(), "Size");
    }

    private static String within(SettingDefinition definition, String stored, int measure, String code) {
        return within(definition, stored, BigDecimal.valueOf(measure), code);
    }

    private static String within(SettingDefinition definition, String stored, BigDecimal measure, String code) {
        if (definition.min() != null && measure.compareTo(definition.min()) < 0) {
            throw refused(definition, "Size".equals(code) ? "TooShort" : code);   // "Size" reads "too long" on screen
        }
        if (definition.max() != null && measure.compareTo(definition.max()) > 0) {
            throw refused(definition, code);
        }
        return stored;
    }

    private static InvalidInputException refused(SettingDefinition definition, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(definition.key(), code)));
    }
}
