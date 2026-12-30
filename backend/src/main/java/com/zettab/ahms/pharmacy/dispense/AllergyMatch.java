package com.zettab.ahms.pharmacy.dispense;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Finds which of a patient's allergy substances are named by a medicine (AHMS-121): a warning for the pharmacist, not
 * a clinical judgement. A recorded substance may list several, and say "allergy" or "allergic to" in English. Each
 * matches when it appears as whole words in one of the medicine's names or ingredients, or one of those appears as
 * whole words in it; an English plural ending in "s" matches its singular. It compares text only, so a substance
 * written in one language does not match a name held only in another, and a different word for the same thing
 * ("oil" and "taila") is not found. No warning does not mean the medicine is safe.
 */
public final class AllergyMatch {

    private static final String ZERO_WIDTH_SPACE = "\u200B";
    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}");
    // Marks are part of the word: Sinhala and Tamil vowel signs are not letters.
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{M}\\p{N}]+");
    private static final Pattern LIST = Pattern.compile("[,;/+&\\n]|\\band\\b", Pattern.CASE_INSENSITIVE);
    private static final Set<String> FILLERS = Set.of("allergy", "allergies", "allergic", "to", "intolerance", "intolerances");
    private static final int SHORTEST_PLURAL = 4;

    private AllergyMatch() {
    }

    /** The substances, as recorded, that one of the medicine's names or ingredients matches. */
    public static List<String> matching(List<String> substances, List<String> namesAndIngredients) {
        List<String> medicine = namesAndIngredients.stream().filter(Objects::nonNull)
            .flatMap(AllergyMatch::readings).toList();
        return substances.stream().filter(Objects::nonNull)
            .filter(recorded -> Stream.concat(Stream.of(recorded), Arrays.stream(LIST.split(recorded)))
                .flatMap(AllergyMatch::readings)
                .anyMatch(allergy -> medicine.stream()
                    .anyMatch(name -> name.contains(allergy) || allergy.contains(name))))
            .toList();
    }

    /** A zero-width space may break two words or sit inside one, so a text is read both ways. */
    private static Stream<String> readings(String text) {
        return Stream.of(text.replace(ZERO_WIDTH_SPACE, " "), text).map(AllergyMatch::words)
            .filter(Objects::nonNull).distinct();
    }

    /** The words of a text between single spaces, so that {@code contains} only finds whole words. */
    private static String words(String text) {
        String plain = INVISIBLE.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).replaceAll("");
        String joined = Arrays.stream(SEPARATORS.split(plain.toLowerCase(Locale.ROOT)))
            .filter(word -> !word.isEmpty() && !FILLERS.contains(word))
            .map(AllergyMatch::singular)
            .collect(Collectors.joining(" "));
        return joined.isEmpty() ? null : " " + joined + " ";
    }

    private static String singular(String word) {
        return word.length() >= SHORTEST_PLURAL && word.endsWith("s") ? word.substring(0, word.length() - 1) : word;
    }
}
