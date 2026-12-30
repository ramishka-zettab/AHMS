package com.zettab.ahms.pharmacy.dispense;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Finds which of a patient's allergy substances are named by a medicine (AHMS-121): a warning for the pharmacist, not
 * a clinical judgement. A substance matches when it appears as whole words in one of the medicine's names or
 * ingredients, or one of those appears as whole words in it. It compares text only, so a substance written in one
 * language does not match a name held only in another, and a different word for the same thing is not found.
 */
public final class AllergyMatch {

    private static final Pattern JOINERS = Pattern.compile("[\\u200C\\u200D]");
    // Marks are part of the word: Sinhala and Tamil vowel signs are not letters.
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{M}\\p{N}]+");

    private AllergyMatch() {
    }

    /** The substances, as recorded, that one of the medicine's names or ingredients matches. */
    public static List<String> matching(List<String> substances, List<String> namesAndIngredients) {
        List<String> medicine = namesAndIngredients.stream().map(AllergyMatch::words)
            .filter(Objects::nonNull).toList();
        return substances.stream().filter(substance -> {
            String allergy = words(substance);
            return allergy != null
                && medicine.stream().anyMatch(name -> name.contains(allergy) || allergy.contains(name));
        }).toList();
    }

    /** The words of a text between single spaces, so that {@code contains} only finds whole words. */
    private static String words(String text) {
        if (text == null) {
            return null;
        }
        String plain = JOINERS.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).replaceAll("");
        String joined = SEPARATORS.matcher(plain.toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
        return joined.isEmpty() ? null : " " + joined + " ";
    }
}
