package com.zettab.ahms.pharmacy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** "Every stock change goes through this service": no other class writes the ledger, the lots or the cost. */
class StockLedgerSingleWriterTest {

    private static final Pattern WRITE = Pattern.compile(
        "(?i)(insert\\s+into|update|delete\\s+from)\\s+pharmacy\\.(stock_ledger|stock_balance|stock_cost|lot)\\b");

    @Test
    void onlyStockServiceWritesStock() throws IOException {
        List<String> writers;
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            writers = files.filter(f -> f.toString().endsWith(".java"))
                .filter(f -> WRITE.matcher(joinedStrings(f)).find())
                .map(f -> f.getFileName().toString())
                .toList();
        }
        assertThat(writers).containsExactly("StockService.java");
    }

    /** The source with string concatenations joined, so SQL split over lines is still seen. */
    private static String joinedStrings(Path file) {
        try {
            return Files.readString(file).replaceAll("\"\\s*\\+\\s*\"", "");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
