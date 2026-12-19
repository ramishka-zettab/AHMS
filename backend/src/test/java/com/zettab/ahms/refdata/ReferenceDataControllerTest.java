package com.zettab.ahms.refdata;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReferenceDataControllerTest {

    private static final String ETAG = "\"abc123\"";

    @Test
    void matchesTheExactWeakListedAndWildcardForms() {
        assertThat(ReferenceDataController.matches(ETAG, ETAG)).isTrue();
        assertThat(ReferenceDataController.matches("W/" + ETAG, ETAG)).isTrue();
        assertThat(ReferenceDataController.matches("\"old\", " + ETAG, ETAG)).isTrue();
        assertThat(ReferenceDataController.matches("*", ETAG)).isTrue();
    }

    @Test
    void doesNotMatchAnOtherVersionOrNoHeader() {
        assertThat(ReferenceDataController.matches("\"old\"", ETAG)).isFalse();
        assertThat(ReferenceDataController.matches(null, ETAG)).isFalse();
    }
}
