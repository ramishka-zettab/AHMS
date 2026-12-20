package com.zettab.ahms.patient.duplicate;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** AHMS-56: scoring is pure; every weight and the threshold come from the rules passed in. */
class DuplicateScorerTest {

    private static final LocalDate DOB = LocalDate.of(1990, 1, 1);
    private static final DuplicateRules RULES = new DuplicateRules(55, 30, 30, 40, 70, 30, 2);

    private static PatientProfile p(long id, String first, String last, LocalDate dob, String mobile, String nic) {
        return new PatientProfile(id, first, last, dob, mobile, nic);
    }

    @Test
    void sameNameAndDobAddUp() {
        DuplicateScore s = DuplicateScorer.score(p(1, "Nimal", "Perera", DOB, null, null),
            p(2, "nimal", "PERERA", DOB, null, null), RULES);
        assertThat(s.score()).isEqualTo(85);
        assertThat(s.reasons()).containsExactly("SAME_NAME", "SAME_DOB");
        assertThat(s.flagged()).isTrue();
    }

    @Test
    void punctuationAndExtraSpacesDoNotChangeANormalisedName() {
        assertThat(NameNormaliser.normalise("  Nimal-  Perera. ")).isEqualTo("nimal perera");
        DuplicateScore s = DuplicateScorer.score(p(1, "Nimal", "Perera", null, null, null),
            p(2, "Nimal.", "Perera", DOB, null, null), RULES);
        assertThat(s.reasons()).containsExactly("SAME_NAME");
    }

    @Test
    void similarNameDoesNotAlsoCountAsSameName() {
        DuplicateScore s = DuplicateScorer.score(p(1, "Nimal", "Perera", null, null, null),
            p(2, "Nimmal", "Perera", null, null, null), RULES);
        assertThat(s.score()).isEqualTo(30);
        assertThat(s.reasons()).containsExactly("SIMILAR_NAME");
    }

    @Test
    void namesFurtherApartThanTheAllowedEditsDoNotMatch() {
        DuplicateScore s = DuplicateScorer.score(p(1, "Nimal", "Perera", null, null, null),
            p(2, "Kamal", "Silva", null, null, null), RULES);
        assertThat(s.score()).isZero();
        assertThat(s.reasons()).isEmpty();
        assertThat(s.flagged()).isFalse();
    }

    @Test
    void nicIsComparedWithoutCaseAndPhoneByDigits() {
        DuplicateScore s = DuplicateScorer.score(p(1, "Kamal", "Silva", null, "0771234567", "901234567v"),
            p(2, "Nimal", "Perera", null, "0771234567", "901234567V"), RULES);
        assertThat(s.reasons()).containsExactly("SAME_PHONE", "SAME_NIC");
        assertThat(s.score()).isEqualTo(110);
    }

    @Test
    void anEmptyNicOrPhoneNeverMatches() {
        DuplicateScore s = DuplicateScorer.score(p(1, "Kamal", "Silva", null, "", " "),
            p(2, "Nimal", "Perera", null, "", " "), RULES);
        assertThat(s.score()).isZero();
        DuplicateScore n = DuplicateScorer.score(p(1, "Kamal", "Silva", null, null, null),
            p(2, "Nimal", "Perera", null, null, null), RULES);
        assertThat(n.reasons()).isEmpty();
    }

    @Test
    void thresholdBoundaryTwentyNineIsNotFlaggedThirtyIs() {
        PatientProfile a = p(1, "Kamal", "Silva", DOB, null, null);
        PatientProfile b = p(2, "Nimal", "Perera", DOB, null, null);
        assertThat(DuplicateScorer.score(a, b, new DuplicateRules(55, 30, 29, 40, 70, 30, 2)).flagged()).isFalse();
        assertThat(DuplicateScorer.score(a, b, new DuplicateRules(55, 30, 30, 40, 70, 30, 2)).flagged()).isTrue();
    }

    @Test
    void weightsComeFromTheRulesNotFromConstants() {
        PatientProfile a = p(1, "Kamal", "Silva", DOB, null, null);
        PatientProfile b = p(2, "Nimal", "Perera", DOB, null, null);
        assertThat(DuplicateScorer.score(a, b, new DuplicateRules(1, 1, 7, 1, 1, 5, 0)).score()).isEqualTo(7);
    }

    @Test
    void rulesAreBuiltFromTheStoredKeys() {
        DuplicateRules r = DuplicateRules.from(java.util.Map.of("SAME_NAME", 1, "SIMILAR_NAME", 2, "SAME_DOB", 3,
            "SAME_PHONE", 4, "SAME_NIC", 5, "FLAG_THRESHOLD", 6, "SIMILAR_NAME_MAX_EDITS", 7));
        assertThat(r).isEqualTo(new DuplicateRules(1, 2, 3, 4, 5, 6, 7));
    }

    @Test
    void aMissingRuleKeyIsRefused() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> DuplicateRules.from(java.util.Map.of("SAME_NAME", 1)))
            .isInstanceOf(IllegalStateException.class);
    }
}
