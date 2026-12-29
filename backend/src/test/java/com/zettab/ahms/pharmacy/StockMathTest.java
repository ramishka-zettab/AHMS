package com.zettab.ahms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class StockMathTest {

    private static BigDecimal n(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    @Test
    void quantitiesConvertExactlyToTheBaseUnit() {
        assertThat(StockMath.toBase(n("2.5"), n("1000.000"))).hasValueSatisfying(
            q -> assertThat(q).isEqualByComparingTo("2500"));
        assertThat(StockMath.toBase(n("0.0005"), n("1000"))).hasValueSatisfying(
            q -> assertThat(q).isEqualByComparingTo("0.5"));
        assertThat(StockMath.toBase(n("-999999999.999"), n("1"))).isPresent();
    }

    @Test
    void aQuantityThatWouldBeRoundedOrDoesNotFitIsRefused() {
        assertThat(StockMath.toBase(n("0.0001"), n("1"))).isEmpty();
        assertThat(StockMath.toBase(n("1000000000"), n("1"))).isEmpty();
        assertThat(StockMath.toBase(n("1E+500000000"), n("1000"))).isEmpty();
        assertThat(StockMath.toBase(n("1E-500000000"), n("1000"))).isEmpty();
    }

    @Test
    void aCostPerEnteredUnitBecomesACostPerBaseUnitAtFourDecimals() {
        assertThat(StockMath.costPerBase(n("1500"), n("1000"))).hasValue(n("1.5000"));
        assertThat(StockMath.costPerBase(n("2"), n("3"))).hasValue(n("0.6667"));
        assertThat(StockMath.costPerBase(n("10000000000"), n("1"))).isEmpty();
        assertThat(StockMath.costPerBase(n("1E+500000000"), n("1"))).isEmpty();
    }

    @Test
    void theAverageMovesWithWhatComesInAtAnotherCost() {
        // on hand, average, quantity, value of that quantity -> new average
        for (String[] row : Arrays.asList(
            new String[] {"0", null, "10", "20", "2.0000"},
            new String[] {"10", "2", "30", "120", "3.5000"},
            new String[] {"0", "5", "10", "70", "7.0000"},        // empty stock: the receipt's cost
            new String[] {"10", "2", "10", null, "2"},            // cost unknown: unchanged, never zero
            new String[] {"10", null, "10", "30", "3.0000"},      // first known cost
            new String[] {"0", null, "10", null, null},
            new String[] {"2", "1", "1", "2", "1.3333"},
            new String[] {"1", "0", "1", "0.0001", "0.0001"},     // half up
            new String[] {"10", "2", "-10", "-30", "2"},          // reversal to nothing keeps the average
            new String[] {"10", "2", "-5", "-30", "2"},           // would be negative: keep
            new String[] {"20", "3", "-10", "-40", "2.0000"},
            new String[] {"10", null, "-5", "-10", null})) {
            BigDecimal result = StockMath.average(n(row[0]), n(row[1]), n(row[2]), n(row[3]));
            if (row[4] == null) {
                assertThat(result).as(Arrays.toString(row)).isNull();
            } else {
                assertThat(result).as(Arrays.toString(row)).isEqualByComparingTo(row[4]);
            }
        }
    }
}
