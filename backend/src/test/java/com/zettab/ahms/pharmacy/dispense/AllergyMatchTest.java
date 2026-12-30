package com.zettab.ahms.pharmacy.dispense;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** AHMS-121 step 2: an allergy that matches a medicine's name or ingredient is warned about. */
class AllergyMatchTest {

    @Test
    void substanceThatIsAWordOfTheNameMatchesInAnyCase() {
        assertThat(AllergyMatch.matching(List.of("SESAME"), List.of("Sesame oil"))).containsExactly("SESAME");
    }

    @Test
    void nameWrittenInsideTheSubstanceMatches() {
        assertThat(AllergyMatch.matching(List.of("allergic to Triphala churna"), List.of("Triphala churna")))
            .containsExactly("allergic to Triphala churna");
    }

    @Test
    void ingredientMatches() {
        assertThat(AllergyMatch.matching(List.of("sesame"), List.of("Mahanarayana taila", "Sesame oil")))
            .containsExactly("sesame");
    }

    @Test
    void wordsThatOnlySayItIsAnAllergyDoNotHideTheSubstance() {
        assertThat(AllergyMatch.matching(List.of("sesame allergy", "Allergic to sesame"), List.of("Sesame oil")))
            .containsExactly("sesame allergy", "Allergic to sesame");
    }

    @Test
    void thePluralsOfThoseWordsDoNotHideItEither() {
        for (String recorded : List.of("sesame allergies", "Allergies: sesame", "sesame intolerances")) {
            assertThat(AllergyMatch.matching(List.of(recorded), List.of("Sesame oil"))).containsExactly(recorded);
        }
    }

    @Test
    void eachSubstanceOfAListedRecordIsMatched() {
        for (String recorded : List.of("Sesame, groundnut", "groundnut and sesame", "groundnut/sesame")) {
            assertThat(AllergyMatch.matching(List.of(recorded), List.of("Sesame oil"))).containsExactly(recorded);
        }
    }

    @Test
    void invisibleCharactersDoNotHideAMatch() {
        for (String recorded : List.of("ses\u00adame", "ses\u2060ame", "ses\u200bame")) {
            assertThat(AllergyMatch.matching(List.of(recorded), List.of("Sesame oil"))).containsExactly(recorded);
        }
        assertThat(AllergyMatch.matching(List.of("තල\u200bතෙල්"), List.of("තල තෙල්"))).hasSize(1);
    }

    @Test
    void aPluralMatchesItsSingular() {
        assertThat(AllergyMatch.matching(List.of("Peanuts"), List.of("Peanut oil"))).containsExactly("Peanuts");
    }

    @Test
    void partOfAWordDoesNotMatch() {
        assertThat(AllergyMatch.matching(List.of("nut"), List.of("Nutmeg powder", "Coconut oil"))).isEmpty();
    }

    @Test
    void punctuationAndSpacingDoNotHideAMatch() {
        assertThat(AllergyMatch.matching(List.of("castor  oil,"), List.of("Castor-oil (refined)")))
            .containsExactly("castor  oil,");
    }

    @Test
    void sinhalaAndTamilNamesMatchWholeWordsWhateverTheJoiners() {
        // "thala thel" (sesame oil): the allergy names the first word, typed with a zero-width joiner after it.
        assertThat(AllergyMatch.matching(List.of("තල\u200D"), List.of("තල තෙල්"))).hasSize(1);
        assertThat(AllergyMatch.matching(List.of("எள்"), List.of("எள் எண்ணெய்"))).hasSize(1);
    }

    @Test
    void blankAndUnknownValuesAreIgnored() {
        assertThat(AllergyMatch.matching(java.util.Arrays.asList(" ", "--", null), java.util.Arrays.asList(null, "", "Oil")))
            .isEmpty();
    }
}
