package com.zettab.ahms.shared.csv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class CsvTest {

    @Test
    void readsRowsWithEitherLineEndingAndAByteOrderMark() {
        assertThat(Csv.parse("\uFEFFa,b\r\n1,2\n3,\n"))
            .containsExactly(List.of("a", "b"), List.of("1", "2"), List.of("3", ""));
    }

    @Test
    void keepsCommasQuotesAndNewLinesInsideQuotes() {
        assertThat(Csv.parse("\"a,b\",\"say \"\"hi\"\"\",\"two\nlines\""))
            .containsExactly(List.of("a,b", "say \"hi\"", "two\nlines"));
    }

    @Test
    void refusesAQuoteThatIsNeverClosed() {
        assertThatThrownBy(() -> Csv.parse("a,\"b")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anEmptyTextHasNoRows() {
        assertThat(Csv.parse("")).isEmpty();
    }
}
