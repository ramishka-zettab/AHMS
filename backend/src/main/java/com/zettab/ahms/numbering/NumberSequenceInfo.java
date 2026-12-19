package com.zettab.ahms.numbering;

/** One document type as the admin screen sees it. {@code next} is what the next issued number would look like. */
public record NumberSequenceInfo(String docType, String name, String format, ResetRule reset, long lastValue,
        String next) {
}
