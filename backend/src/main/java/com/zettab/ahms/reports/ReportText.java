package com.zettab.ahms.reports;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.PropertyResourceBundle;
import java.util.ResourceBundle;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The words and formats of one report language, so screen, PDF and CSV read the same. A missing key is an error:
 * there is no fallback to another language. Dates and numbers never depend on the server's locale or time zone.
 */
public final class ReportText {

    private static final DateTimeFormatter DATE_TIME =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ReportPeriod.ZONE);
    private static final String NUMBER = "#,##0.###";
    private static final Map<ReportLanguage, ResourceBundle> BUNDLES = new ConcurrentHashMap<>();

    private final ReportLanguage language;
    private final ResourceBundle bundle;

    private ReportText(ReportLanguage language, ResourceBundle bundle) {
        this.language = language;
        this.bundle = bundle;
    }

    static ReportText of(ReportLanguage language) {
        return new ReportText(language, BUNDLES.computeIfAbsent(language, ReportText::load));
    }

    private static ResourceBundle load(ReportLanguage language) {
        String path = "/reports/messages/reports_" + language.code() + ".properties";
        try (InputStream in = ReportText.class.getResourceAsStream(path)) {
            return new PropertyResourceBundle(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    ReportLanguage language() {
        return language;
    }

    ResourceBundle bundle() {
        return bundle;
    }

    public String label(String key) {
        return bundle.getString(key);
    }

    /** The name in the report language, or the English one when there is none. */
    public String pick(String en, String si, String ta) {
        String wanted = switch (language) {
            case EN -> en;
            case SI -> si;
            case TA -> ta;
        };
        return wanted == null || wanted.isBlank() ? en : wanted;
    }

    /** A cell as shown on screen and paper. */
    String format(Object value) {
        return switch (value) {
            case null -> "";
            case BigDecimal number -> new DecimalFormat(NUMBER, DecimalFormatSymbols.getInstance(Locale.ROOT)).format(number);
            case Instant instant -> DATE_TIME.format(instant);
            default -> value.toString();
        };
    }
}
