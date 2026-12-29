package com.zettab.ahms.reports;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.List;
import java.util.Locale;

/** The languages a report can be written in, and the one font that holds each script (ADR-0003). */
public enum ReportLanguage {
    EN("Noto Sans"), SI("Noto Sans Sinhala"), TA("Noto Sans Tamil");

    private final String font;

    ReportLanguage(String font) {
        this.font = font;
    }

    String font() {
        return font;
    }

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static ReportLanguage of(String code) {
        for (ReportLanguage language : values()) {
            if (language.code().equals(code)) {
                return language;
            }
        }
        throw new InvalidInputException(List.of(FieldIssue.of("lang", "Unknown")));
    }
}
