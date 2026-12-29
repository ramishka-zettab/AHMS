package com.zettab.ahms.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class ReportTextTest {

    private static Map<String, String> bundle(String language) throws Exception {
        Properties p = new Properties();
        try (InputStream in = ReportTextTest.class.getResourceAsStream(
                "/reports/messages/reports_" + language + ".properties")) {
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        Map<String, String> map = new TreeMap<>();
        p.stringPropertyNames().forEach(k -> map.put(k, p.getProperty(k)));
        return map;
    }

    @Test
    void theThreeBundlesHaveTheSameKeysAndTheirOwnScript() throws Exception {
        Map<String, String> en = bundle("en");
        assertThat(en).isNotEmpty();
        for (var other : Map.of("si", Character.UnicodeScript.SINHALA, "ta", Character.UnicodeScript.TAMIL).entrySet()) {
            Map<String, String> values = bundle(other.getKey());
            assertThat(values.keySet()).isEqualTo(en.keySet());
            values.forEach((key, value) -> assertThat(value.codePoints())
                .as("%s %s", other.getKey(), key)
                .anyMatch(c -> Character.UnicodeScript.of(c) == other.getValue()));
        }
    }

    @Test
    void valuesAreFormattedForColomboAndAFallbackNameIsEnglish() {
        ReportText text = ReportText.of(ReportLanguage.SI);
        assertThat(text.format(Instant.parse("2030-03-10T19:00:00Z"))).isEqualTo("2030-03-11 00:30");
        assertThat(text.format(new BigDecimal("-12500.500"))).isEqualTo("-12,500.5");
        assertThat(text.format(null)).isEmpty();
        assertThat(text.pick("Item", "  ", "x")).isEqualTo("Item");
        assertThat(text.pick("Item", "අයිතමය", null)).isEqualTo("අයිතමය");
    }
}
