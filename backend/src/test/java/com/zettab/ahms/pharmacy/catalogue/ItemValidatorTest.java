package com.zettab.ahms.pharmacy.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.shared.error.FieldIssue;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ItemValidatorTest {

    private static final ItemValidator VALIDATOR = new ItemValidator(Set.of("ML", "BOTTLE", "CARTON"), Set.of("F1"), 500);

    private static BigDecimal n(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    /** A valid item; tests change one thing. */
    private static final class Draft {
        String name = "Test syrup";
        String form = "F1";
        Boolean rxOnly = false;
        String bought = "CARTON";
        String boughtFactor = "12";
        String base = "BOTTLE";
        String dispensed = "BOTTLE";
        String dispensedFactor = null;
        String cost = "100";
        String sale = "120";
        String reorder = "0";

        ItemData data() {
            return new ItemData(name, null, null, null, form, rxOnly, false, false, false, bought, n(boughtFactor), base,
                dispensed, n(dispensedFactor), n(cost), n(sale), n(reorder));
        }
    }

    private static List<String> fields(Draft draft) {
        return VALIDATOR.check(draft.data()).issues().stream().map(FieldIssue::field).toList();
    }

    private static List<String> with(java.util.function.Consumer<Draft> change) {
        Draft draft = new Draft();
        change.accept(draft);
        return fields(draft);
    }

    @Test
    void aValidItemPassesAndTheDispensingFactorFollowsItsUnit() {
        ItemValidator.Result result = VALIDATOR.check(new Draft().data());
        assertThat(result.issues()).isEmpty();
        assertThat(result.item().dispensedFactor()).isEqualByComparingTo("1");
        assertThat(result.item().boughtFactor()).isEqualByComparingTo("12");
    }

    @Test
    void theConversionIsBetweenOneAndTheSetMaximum() {
        assertThat(with(d -> d.boughtFactor = "1")).isEmpty();
        assertThat(with(d -> d.boughtFactor = "500")).isEmpty();
        assertThat(with(d -> d.boughtFactor = "0.999")).containsExactly("boughtFactor");
        assertThat(with(d -> d.boughtFactor = "500.001")).containsExactly("boughtFactor");
        assertThat(with(d -> d.boughtFactor = "1.0001")).containsExactly("boughtFactor");
    }

    @Test
    void costAndPriceAndReorderLevelLimits() {
        assertThat(with(d -> d.cost = "0")).containsExactly("costPrice");
        assertThat(with(d -> d.sale = "100")).isEmpty();
        assertThat(with(d -> d.sale = "99.99")).containsExactly("salePrice");
        assertThat(with(d -> d.sale = "120.001")).containsExactly("salePrice");
        assertThat(with(d -> d.reorder = "-1")).containsExactly("reorderLevel");
        assertThat(with(d -> d.cost = "1e20")).contains("costPrice");
        // A zero written with an absurd scale is something the database cannot store.
        assertThat(with(d -> d.reorder = "0e-999999999")).containsExactly("reorderLevel");
    }

    @Test
    void safetyFlagsAndRequiredFieldsAreNeverDefaulted() {
        assertThat(with(d -> d.rxOnly = null)).containsExactly("rxOnly");
        assertThat(with(d -> d.name = "   ")).containsExactly("nameEn");
        assertThat(with(d -> d.form = "F9")).containsExactly("formCode");
        assertThat(with(d -> d.base = "DRUM")).contains("baseUnit");
        assertThat(with(d -> d.cost = null)).containsExactly("costPrice");
    }

    @Test
    void namesAreTidiedAndOneUnitHasOneFactor() {
        Draft draft = new Draft();
        draft.name = "  Test   syrup ";
        assertThat(VALIDATOR.check(draft.data()).item().nameEn()).isEqualTo("Test syrup");
        assertThat(with(d -> d.dispensedFactor = "2")).containsExactly("dispensedFactor");
        assertThat(with(d -> {
            d.bought = "BOTTLE";
            d.boughtFactor = "3";
        })).containsExactly("boughtFactor");
        assertThat(with(d -> d.dispensed = "ML")).containsExactly("dispensedFactor");
    }

    @Test
    void nonBreakingSpacesAtTheEndsOfANameAreRemoved() {
        assertThat(ItemValidator.tidy("\u00a0Sample\u00a0 syrup\u00a0")).isEqualTo("Sample syrup");
    }
}
