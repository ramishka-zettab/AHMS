package com.zettab.ahms.prescription;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** AHMS-116: the number printed on the paper pad, however it is typed. */
class PaperNumberTest {

    @ParameterizedTest
    @CsvSource(textBlock = """
        P-000123, P-000123
        p-000123, P-000123
        P000123,  P-000123
        000123,   P-000123
        123,      P-000123
        ' p - 1 2 3 ', P-000123
        'P-123456\u00a0', P-123456
        """)
    void isNormalised(String typed, String stored) {
        assertThat(PaperNumber.normalise(typed)).contains(stored);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "P-", "12", "P-12", "1234567", "Q-123", "P--123", "P-12A", "123-456",
        "P-\u0661\u0662\u0663"})
    void anythingElseIsNot(String typed) {
        assertThat(PaperNumber.normalise(typed)).isEmpty();
    }
}
