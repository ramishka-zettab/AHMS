package com.zettab.ahms.refdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class RefSnapshotTest {

    private static RefList list(boolean active, String labelEn) {
        return new RefList("title", "Titles", List.of(
            new RefItem("MR", new RefLabels(labelEn, null, null), 10, true),
            new RefItem("DR", new RefLabels("Dr", "ආචාර්ය", null), 20, active)));
    }

    @Test
    void versionIsStableForSameDataAndChangesWithAnyChange() {
        String base = RefSnapshot.of(List.of(list(true, "Mr"))).version();
        assertThat(RefSnapshot.of(List.of(list(true, "Mr"))).version()).isEqualTo(base);
        assertThat(RefSnapshot.of(List.of(list(false, "Mr"))).version()).isNotEqualTo(base);
        assertThat(RefSnapshot.of(List.of(list(true, "Mister"))).version()).isNotEqualTo(base);
    }

    @Test
    void activeOnlyDropsDeactivatedItemsButKeepsTheVersion() {
        RefSnapshot full = RefSnapshot.of(List.of(list(false, "Mr")));
        RefSnapshot forForms = full.activeOnly();
        assertThat(forForms.lists().get(0).items()).extracting(RefItem::code).containsExactly("MR");
        assertThat(forForms.version()).isEqualTo(full.version());
    }

    @Test
    void blankSinhalaAndTamilLabelsAreStoredAsMissing() {
        RefLabels labels = new RefLabels(" Mr ", "  ", "").normalised();
        assertThat(labels.en()).isEqualTo("Mr");
        assertThat(labels.si()).isNull();
        assertThat(labels.ta()).isNull();
    }
}
