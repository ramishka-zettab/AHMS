package com.zettab.ahms.prescription;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The number printed on a paper prescription pad, stored as {@code P-000123} however it was typed. */
final class PaperNumber {

    private static final Pattern SPACES = Pattern.compile("\\p{IsWhite_Space}+");
    private static final Pattern TYPED = Pattern.compile("P-?([0-9]{3,6})|([0-9]{3,6})");
    private static final int DIGITS = 6;

    private PaperNumber() {
    }

    static Optional<String> normalise(String typed) {
        Matcher match = TYPED.matcher(SPACES.matcher(typed).replaceAll("").toUpperCase(Locale.ROOT));
        if (!match.matches()) {
            return Optional.empty();
        }
        String digits = match.group(1) != null ? match.group(1) : match.group(2);
        return Optional.of("P-" + "0".repeat(DIGITS - digits.length()) + digits);
    }
}
