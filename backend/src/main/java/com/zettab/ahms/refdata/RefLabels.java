package com.zettab.ahms.refdata;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Display text of one item in the three screen languages. English is required; Sinhala and Tamil may be null until
 * the hospital's language reviewer supplies them, and readers then show the English text.
 */
public record RefLabels(
    @NotBlank @Size(max = 200) String en,
    @Size(max = 200) String si,
    @Size(max = 200) String ta) {

    /** A blank Sinhala or Tamil label means "not supplied", so it is stored as null. */
    RefLabels normalised() {
        return new RefLabels(en.strip(), blankToNull(si), blankToNull(ta));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
