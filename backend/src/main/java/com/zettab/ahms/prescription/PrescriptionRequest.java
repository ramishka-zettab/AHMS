package com.zettab.ahms.prescription;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * A paper prescription as the pharmacist typed it.
 *
 * @param entryKey      made by the client; sending it again saves nothing twice
 * @param visitId       the visit it was written at; the patient is taken from it
 * @param paperNo       the number printed on the paper, or blank when {@code noPaperNumber}
 * @param noPaperNumber says that the paper has no printed number, so that a forgotten one is not saved as none
 * @param checked       the pharmacist compared every line with the paper
 */
public record PrescriptionRequest(@NotNull UUID entryKey, Long visitId, @NotNull Long doctorId,
        @Size(max = 20) String paperNo, Boolean noPaperNumber, @NotNull @AssertTrue Boolean checked,
        @NotNull @Size(min = 1, max = 50) List<@NotNull @Valid Line> lines) {

    /** PostgreSQL cannot store a NUL character in text. */
    private static final String STORABLE = "[^\\x00]*";

    /** A space of any kind: what {@code strip()} removes, and the non-breaking ones that {@code @NotBlank} lets by. */
    private static final String SPACE = "\\p{javaWhitespace}\\p{IsWhite_Space}";

    /** Storable text that is more than spaces. */
    static final String WRITTEN = "[" + SPACE + "]*+[^\\x00" + SPACE + "][^\\x00]*+";

    PrescriptionRequest atVisit(long visit) {
        return new PrescriptionRequest(entryKey, visit, doctorId, paperNo, noPaperNumber, checked, lines);
    }

    /** @param days whole days; a decimal type so that a fraction is refused, not cut off */
    public record Line(@NotNull Long itemId,
            @NotBlank @Size(max = 200) @Pattern(regexp = WRITTEN) String dose,
            @Size(max = 49) @Pattern(regexp = STORABLE) String frequencyCode,
            @Size(max = 49) @Pattern(regexp = STORABLE) String whenCode,
            @NotNull @Positive @Digits(integer = 5, fraction = 0) BigDecimal days,
            @NotNull @Positive @Digits(integer = 9, fraction = 3) BigDecimal qty) {
    }
}
