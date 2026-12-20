package com.zettab.ahms.numbering;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A number pattern such as {@code INV-{YYYY}-{NNNNNN}}. Tokens: {@code {YYYY}} the year, {@code {NNN...}} the counter
 * padded to as many digits as there are N (at least 3, at most 12; a bigger counter is never cut off), and
 * {@code {DEVICE}} the issuing computer's short name. Everything else is literal text from a small safe set.
 * Exactly one counter is required. A yearly reset needs {@code {YYYY}}, otherwise a new year would repeat numbers.
 */
public final class NumberFormat {

    public static final int MAX_LENGTH = 60;
    static final int MIN_DIGITS = 3;
    static final int MAX_DIGITS = 12;
    private static final String FIELD = "format";
    private static final Pattern TOKEN = Pattern.compile("\\{([^{}]*)}");
    private static final Pattern COUNTER = Pattern.compile("N{" + MIN_DIGITS + "," + MAX_DIGITS + "}");
    private static final Pattern LITERAL = Pattern.compile("[A-Za-z0-9._/ -]*");
    private static final Pattern DEVICE_NAME = Pattern.compile("[A-Z][A-Z0-9]{0,19}");

    private final String pattern;
    private final int digits;
    private final boolean needsDevice;

    private NumberFormat(String pattern, int digits, boolean needsDevice) {
        this.pattern = pattern;
        this.digits = digits;
        this.needsDevice = needsDevice;
    }

    /** Checks the pattern and returns it, or throws {@link InvalidInputException} for field {@code format}. */
    public static NumberFormat parse(String pattern, ResetRule reset) {
        if (pattern == null || pattern.isBlank() || pattern.length() > MAX_LENGTH) {
            throw refused("NumberFormatLength");
        }
        int counters = 0;
        int digits = 0;
        boolean year = false;
        boolean device = false;
        int last = 0;
        Matcher m = TOKEN.matcher(pattern);
        while (m.find()) {
            requireLiteral(pattern.substring(last, m.start()));
            last = m.end();
            String name = m.group(1);
            if (COUNTER.matcher(name).matches()) {
                counters++;
                digits = name.length();
            } else if (name.equals("YYYY")) {
                year = true;
            } else if (name.equals("DEVICE")) {
                device = true;
            } else {
                throw refused("NumberFormatToken");
            }
        }
        requireLiteral(pattern.substring(last));
        if (counters != 1) {
            throw refused("NumberFormatCounter");
        }
        if (reset == ResetRule.YEARLY && !year) {
            throw refused("NumberFormatYearRequired");
        }
        return new NumberFormat(pattern, digits, device);
    }

    public boolean needsDevice() {
        return needsDevice;
    }

    public String pattern() {
        return pattern;
    }

    /** Fills in the tokens. {@code device} is needed only when the pattern has {@code {DEVICE}}. */
    public String render(long value, int year, String device) {
        if (needsDevice && (device == null || !DEVICE_NAME.matcher(device).matches())) {
            throw new IllegalArgumentException("A valid device short name is needed for this number format");
        }
        String counter = String.format("%0" + digits + "d", value);
        String out = TOKEN.matcher(pattern).replaceAll(r -> {
            String name = r.group(1);
            String text = name.equals("YYYY") ? String.format("%04d", year)
                : name.equals("DEVICE") ? device : counter;
            return Matcher.quoteReplacement(text);
        });
        return out;
    }

    private static void requireLiteral(String text) {
        if (text.indexOf('{') >= 0 || text.indexOf('}') >= 0 || !LITERAL.matcher(text).matches()) {
            throw refused("NumberFormatCharacters");
        }
    }

    private static InvalidInputException refused(String code) {
        return new InvalidInputException(List.of(FieldIssue.of(FIELD, code)));
    }
}
