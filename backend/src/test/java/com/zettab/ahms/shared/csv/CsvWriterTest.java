package com.zettab.ahms.shared.csv;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class CsvWriterTest {

    @Test
    void textThatASpreadsheetWouldRunIsGuarded() {
        for (String start : new String[] {"=", "+", "-", "@", "\t", "\r"}) {
            assertThat(CsvWriter.cell(start + "x")).as("starts with %s", (int) start.charAt(0)).contains("'" + start + "x");
        }
    }

    @Test
    void specialCharactersAreQuoted() {
        assertThat(CsvWriter.cell("a,b")).isEqualTo("\"a,b\"");
        assertThat(CsvWriter.cell("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(CsvWriter.cell("two\nlines")).isEqualTo("\"two\nlines\"");
    }

    @Test
    void numbersStayNumbersAndNullIsEmpty() {
        assertThat(CsvWriter.cell(new BigDecimal("-30.500"))).isEqualTo("-30.5");
        assertThat(CsvWriter.cell(new BigDecimal("1000.000"))).isEqualTo("1000");
        assertThat(CsvWriter.cell(null)).isEmpty();
    }

    @Test
    void aLineEndsWithCrLf() {
        StringBuilder out = new StringBuilder();
        CsvWriter.line(out, Arrays.asList("a", null, new BigDecimal("2")));
        assertThat(out).hasToString("a,,2\r\n");
    }
}
