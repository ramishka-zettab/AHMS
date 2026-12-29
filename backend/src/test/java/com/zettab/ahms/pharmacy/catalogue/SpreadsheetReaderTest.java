package com.zettab.ahms.pharmacy.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/** The import's file reader and its limits, with synthetic files only. */
class SpreadsheetReaderTest {

    private static final SpreadsheetReader READER = new SpreadsheetReader(3, 200_000);

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] workbook(Consumer<XSSFWorkbook> content) throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            content.accept(book);
            book.write(out);
            return out.toByteArray();
        }
    }

    private static void refused(byte[] file, String reason) {
        assertThatThrownBy(() -> READER.read(file)).isInstanceOfSatisfying(InvalidInputException.class,
            e -> assertThat(e.issues().get(0).messageKey()).isEqualTo("validation." + reason));
    }

    private static List<String> texts(SpreadsheetReader.Row row) {
        return row.cells().stream().map(SpreadsheetReader.Cell::text).toList();
    }

    @Test
    void csvKeepsQuotesCommasNewLinesSinhalaAndRowNumbers() {
        List<SpreadsheetReader.Row> rows = READER.read(utf8("\uFEFFa,b\r\n\"x, \"\"y\"\"\",ශ්\u200Dරී\r\n\r\n\"two\nlines\",2"));
        assertThat(rows).extracting(SpreadsheetReader.Row::number).containsExactly(1, 2, 4);
        assertThat(texts(rows.get(0))).containsExactly("a", "b");
        assertThat(texts(rows.get(1))).containsExactly("x, \"y\"", "ශ්\u200Dරී");
        assertThat(texts(rows.get(2))).containsExactly("two\nlines", "2");
    }

    @Test
    void xlsxGivesTheSameTextAndMarksFormulas() throws IOException {
        byte[] file = workbook(book -> {
            var sheet = book.createSheet("list");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("name");
            header.createCell(2).setCellValue("ශ්\u200Dරී");
            var row = sheet.createRow(4);
            row.createCell(0).setCellValue(0.1 + 0.2);
            row.createCell(1).setCellValue(true);
            row.createCell(2).setCellFormula("1+1");
        });
        List<SpreadsheetReader.Row> rows = READER.read(file);
        assertThat(rows).extracting(SpreadsheetReader.Row::number).containsExactly(1, 5);
        assertThat(texts(rows.get(0))).containsExactly("name", "", "ශ්\u200Dරී");
        assertThat(texts(rows.get(1)).subList(0, 2)).containsExactly("0.3", "YES");
        assertThat(rows.get(1).cell(2).formula()).isTrue();
        assertThat(rows.get(1).cell(0).formula()).isFalse();
    }

    @Test
    void anErrorValueIsMarkedSoThatItIsNotTakenForText() throws IOException {
        byte[] file = workbook(book -> {
            var row = book.createSheet("s").createRow(0);
            row.createCell(0).setCellErrorValue(FormulaError.NA.getCode());
            row.createCell(1).setCellValue("#N/A");
        });
        SpreadsheetReader.Row row = READER.read(file).get(0);
        assertThat(row.cell(0).error()).isTrue();
        assertThat(row.cell(1).error()).isFalse();
    }

    @Test
    void aDateCellReadsAsADateInEitherDateSystem() throws IOException {
        for (boolean from1904 : new boolean[] {false, true}) {
            byte[] file = workbook(book -> {
                if (from1904) {
                    book.getCTWorkbook().getWorkbookPr().setDate1904(true);
                }
                var style = book.createCellStyle();
                style.setDataFormat(book.createDataFormat().getFormat("dd/mm/yyyy"));
                var row = book.createSheet("s").createRow(0);
                var date = row.createCell(0);
                date.setCellValue(LocalDate.of(2031, 5, 17));
                date.setCellStyle(style);
                row.createCell(1).setCellValue(46000);
            });
            SpreadsheetReader.Row row = READER.read(file).get(0);
            assertThat(row.cell(0).text()).isEqualTo("2031-05-17");
            assertThat(row.cell(1).text()).isEqualTo("46000");
        }
    }

    /**
     * "12/2027" typed into a spreadsheet is stored as the 1st, and "6/28" as a day of this year: the missing part was
     * filled in by the program, so such a cell is not taken for a date.
     */
    @Test
    void aDateCellThatDoesNotShowItsDayAndYearStaysANumber() throws IOException {
        String[] partial = {"mmm-yy", "d-mmm", "mm/yyyy", "dddd, mmm yyyy", "[$-409]mmm-yy", "\"day\" mmm yyyy"};
        String[] full = {"d-mmm-yy", "yyyy-mm-dd", "[$-409]d mmmm yyyy", "m/d/yy"};
        byte[] file = workbook(book -> {
            var row = book.createSheet("s").createRow(0);
            int column = 0;
            for (String format : Stream.concat(Stream.of(partial), Stream.of(full)).toList()) {
                var style = book.createCellStyle();
                style.setDataFormat(book.createDataFormat().getFormat(format));
                var cell = row.createCell(column++);
                cell.setCellValue(LocalDate.of(2031, 5, 17));
                cell.setCellStyle(style);
            }
        });
        SpreadsheetReader.Row row = READER.read(file).get(0);
        for (int c = 0; c < partial.length + full.length; c++) {
            assertThat(row.cell(c).text()).as("cell " + c).matches(c < partial.length ? "\\d+" : "2031-05-17");
        }
    }

    /** A spreadsheet turns a typed "MAR27" into a date: what the file holds is no longer the batch number. */
    @Test
    void aDateWhereTextBelongsIsRefused() throws IOException {
        byte[] file = workbook(book -> {
            var sheet = book.createSheet("s");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("batch_no");
            header.createCell(1).setCellValue("expiry_date");
            var row = sheet.createRow(1);
            String[] formats = {"mmm-yy", "d-mmm-yy"};
            for (int c = 0; c < formats.length; c++) {
                var style = book.createCellStyle();
                style.setDataFormat(book.createDataFormat().getFormat(formats[c]));
                var cell = row.createCell(c);
                cell.setCellValue(LocalDate.of(2031, 3, 1));
                cell.setCellStyle(style);
            }
            var partialAlone = sheet.createRow(2).createCell(0);
            partialAlone.setCellValue(LocalDate.of(2031, 3, 1));
            partialAlone.setCellStyle(row.getCell(0).getCellStyle());
        });
        ImportSheet sheet = ImportSheet.of(READER.read(file), List.of("batch_no", "expiry_date"), List.of());
        for (SpreadsheetReader.Row row : sheet.data()) {
            List<FieldIssue> issues = new ArrayList<>();
            assertThat(sheet.values(row, Set.of("batch_no"), issues)).doesNotContainKey("batch_no");
            assertThat(issues).containsExactly(FieldIssue.of("batchNo", "dateNotText"));
        }
    }

    /** "1/2" typed for half a bottle is stored as a day count of some 46,000; "1:30" as 0.0625. */
    @Test
    void aDateOrTimeWhereANumberBelongsIsRefused() throws IOException {
        byte[] file = workbook(book -> {
            var sheet = book.createSheet("s");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("quantity");
            header.createCell(1).setCellValue("expiry_date");
            String[] formats = {"d-mmm", "h:mm", "d-mmm-yy"};
            double[] stored = {46024, 0.0625, 46024};
            for (int r = 0; r < formats.length; r++) {
                var style = book.createCellStyle();
                style.setDataFormat(book.createDataFormat().getFormat(formats[r]));
                var row = sheet.createRow(r + 1);
                var quantity = row.createCell(0);
                quantity.setCellValue(stored[r]);
                quantity.setCellStyle(style);
                row.createCell(1).setCellValue("2031-05-17");
            }
        });
        ImportSheet sheet = ImportSheet.of(READER.read(file), List.of("quantity", "expiry_date"), List.of());
        for (SpreadsheetReader.Row row : sheet.data()) {
            List<FieldIssue> issues = new ArrayList<>();
            assertThat(sheet.values(row, Set.of(), issues)).doesNotContainKey("quantity");
            assertThat(issues).containsExactly(FieldIssue.of("quantity", "dateNotText"));
        }
    }

    /** Hidden or filtered-out rows are not on the screen, so nobody means them to be posted. */
    @Test
    void aHiddenRowIsRefused() throws IOException {
        byte[] file = workbook(book -> {
            var sheet = book.createSheet("s");
            sheet.createRow(0).createCell(0).setCellValue("batch_no");
            sheet.createRow(1).createCell(0).setCellValue("B1");
            var hidden = sheet.createRow(2);
            hidden.createCell(0).setCellValue("B2");
            hidden.setZeroHeight(true);
        });
        ImportSheet sheet = ImportSheet.of(READER.read(file), List.of("batch_no"), List.of());
        List<FieldIssue> shown = new ArrayList<>();
        sheet.values(sheet.data().get(0), Set.of("batch_no"), shown);
        assertThat(shown).isEmpty();
        List<FieldIssue> hidden = new ArrayList<>();
        sheet.values(sheet.data().get(1), Set.of("batch_no"), hidden);
        assertThat(hidden).containsExactly(FieldIssue.of("row", "hiddenRow"));
    }

    /** "000123" kept by a number format is stored as 123, and "2E10" as 20000000000. */
    @Test
    void aNumberShownDifferentlyIsRefusedWhereTextBelongs() throws IOException {
        byte[] file = workbook(book -> {
            var sheet = book.createSheet("s");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("batch_no");
            header.createCell(1).setCellValue("quantity");
            var zeros = book.createCellStyle();
            zeros.setDataFormat(book.createDataFormat().getFormat("000000"));
            var scientific = book.createCellStyle();
            scientific.setDataFormat((short) 11);
            var text = book.createCellStyle();
            text.setDataFormat((short) 49);
            double[] stored = {123, 2e10, 123456789012345678d, 12345, 678};
            var styles = new org.apache.poi.ss.usermodel.CellStyle[] {zeros, scientific, null, null, text};
            for (int r = 0; r < stored.length; r++) {
                var row = sheet.createRow(r + 1);
                var batch = row.createCell(0);
                batch.setCellValue(stored[r]);
                if (styles[r] != null) {
                    batch.setCellStyle(styles[r]);
                }
                // The same formats are no concern where a number belongs.
                var quantity = row.createCell(1);
                quantity.setCellValue(3);
                quantity.setCellStyle(zeros);
            }
        });
        ImportSheet sheet = ImportSheet.of(new SpreadsheetReader(10, 1024 * 1024).read(file),
            List.of("batch_no", "quantity"), List.of());
        for (int r = 0; r < 5; r++) {
            List<FieldIssue> issues = new ArrayList<>();
            var values = sheet.values(sheet.data().get(r), Set.of("batch_no"), issues);
            assertThat(values).containsEntry("quantity", "3");
            if (r < 3) {
                assertThat(issues).as("row " + r).containsExactly(FieldIssue.of("batchNo", "numberNotText"));
            } else {
                assertThat(issues).as("row " + r).isEmpty();
            }
        }
    }

    /** Scanning a format costs its length, so one longer than a spreadsheet allows is not looked at. */
    @Test
    void anOverlongNumberFormatIsNotTakenForADate() throws IOException {
        byte[] file = workbook(book -> {
            var style = book.createCellStyle();
            style.setDataFormat(book.createDataFormat().getFormat("dd/mm/yyyy" + " ".repeat(300)));
            var cell = book.createSheet("s").createRow(0).createCell(0);
            cell.setCellValue(46000);
            cell.setCellStyle(style);
        });
        assertThat(READER.read(file).get(0).cell(0).text()).isEqualTo("46000");
    }

    /** Cells written over each other would never reach the row or column limits. */
    @Test
    void cellsOutOfColumnOrderRefuseTheFile() throws IOException {
        byte[] file = workbook(book -> {
            var row = book.createSheet("s").createRow(0);
            row.createCell(0).setCellValue(1);
            row.createCell(1).setCellValue(2);
        });
        refused(withSheetText(file, "r=\"B1\"", "r=\"A1\""), "fileFormat");
    }

    /** Elements inside their own kind are read again and again: seconds of work, or all the memory. */
    @Test
    void rowsCellsAndSharedStringsInsideThemselvesRefuseTheFile() throws IOException {
        byte[] file = workbook(book -> book.createSheet("s").createRow(0).createCell(0).setCellValue("x"));
        String sheet = "xl/worksheets/sheet1.xml";
        refused(withPartText(withPartText(file, sheet, "<row ", "<row r=\"1\"><row "), sheet, "</row>", "</row></row>"),
            "fileFormat");
        refused(withPartText(withPartText(file, sheet, "<c ", "<c r=\"A1\"><c "), sheet, "</c>", "</c></c>"),
            "fileFormat");
        String strings = "xl/sharedStrings.xml";
        refused(withPartText(withPartText(file, strings, "<si>", "<si><si>"), strings, "</si>", "</si></si>"),
            "fileFormat");
        refused(withPartText(withPartText(file, strings, "<si>", "<si>" + "<r>".repeat(100)), strings, "</si>",
            "</r>".repeat(100) + "</si>"), "fileFormat");
    }

    /** Decoding a string costs its length: once for each string, not once for each cell that points at it. */
    @Test
    void aSharedStringUsedByManyCellsIsDecodedOnce() throws IOException {
        byte[] file = workbook(book -> book.createSheet("s").createRow(0).createCell(0).setCellValue("x"));
        // 500 spaces once decoded, so every row is blank and the row limit does not apply.
        file = withPartText(file, "xl/sharedStrings.xml", ">x</t>", ">" + "_x0020_".repeat(500) + "</t>");
        StringBuilder rows = new StringBuilder();
        Random random = new Random(1);
        for (int i = 0; i < 18_000; i++) {
            // Text that does not compress, or the zip library takes the file for a bomb.
            byte[] noise = new byte[70];
            random.nextBytes(noise);
            rows.append("<row><!--").append(HexFormat.of().formatHex(noise)).append("-->")
                .append("<c t=\"s\"><v>0</v></c>".repeat(SpreadsheetReader.MAX_COLUMNS)).append("</row>");
        }
        byte[] crafted = withSheetText(file, "</sheetData>", rows + "</sheetData>");
        assertThat(crafted.length).isLessThan(2 * 1024 * 1024);
        SpreadsheetReader reader = new SpreadsheetReader(3, 20 * 1024 * 1024);

        // About 30 s when each cell decodes the string, about a second when it is kept.
        assertTimeout(Duration.ofSeconds(10), () -> assertThatThrownBy(() -> reader.read(crafted))
            .isInstanceOfSatisfying(InvalidInputException.class,
                e -> assertThat(e.issues().get(0).messageKey()).isEqualTo("validation.fileEmpty")));
    }

    /** The same workbook with a piece of its first sheet's XML replaced. */
    private static byte[] withSheetText(byte[] file, String from, String to) throws IOException {
        return withPartText(file, "xl/worksheets/sheet1.xml", from, to);
    }

    private static byte[] withPartText(byte[] file, String part, String from, String to) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(file));
                ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                byte[] content = in.readAllBytes();
                if (entry.getName().equals(part)) {
                    String xml = new String(content, StandardCharsets.UTF_8);
                    assertThat(xml).contains(from);
                    content = utf8(xml.replace(from, to));
                }
                zip.putNextEntry(new ZipEntry(entry.getName()));
                zip.write(content);
            }
        }
        return out.toByteArray();
    }

    @Test
    void wrongOrUnreadableFilesAreRefused() throws IOException {
        refused(new byte[0], "fileEmpty");
        refused(utf8("\n\n"), "fileEmpty");
        refused(new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0}, "fileEncoding");
        refused(new byte[] {'a', 0, 'b'}, "fileType");
        refused(new byte[] {'a', (byte) 0xFF}, "fileEncoding");
        refused(utf8("a,\"b"), "fileFormat");
        refused(utf8("PK this is not a workbook"), "fileFormat");
        refused(workbook(book -> {
            book.createSheet("one").createRow(0).createCell(0).setCellValue("a");
            book.createSheet("two");
        }), "fileSheets");
    }

    @Test
    void aHiddenSheetIsIgnored() throws IOException {
        byte[] file = workbook(book -> {
            book.createSheet("old").createRow(0).createCell(0).setCellValue("old");
            book.createSheet("list").createRow(0).createCell(0).setCellValue("new");
            book.setActiveSheet(1);
            book.setSheetVisibility(0, SheetVisibility.HIDDEN);
        });
        assertThat(texts(READER.read(file).get(0))).containsExactly("new");
    }

    @Test
    void limitsOnRowsColumnsCellsAndUnpackedSize() throws IOException {
        assertThat(READER.read(utf8("h\n1\n2\n3\n"))).hasSize(4);
        refused(utf8("h\n1\n2\n3\n4"), "fileTooManyRows");
        refused(utf8("a,".repeat(30)), "fileTooManyColumns");
        refused(utf8("a".repeat(501)), "fileCellTooLong");
        refused(workbook(book -> book.createSheet("s").createRow(0).createCell(30).setCellValue("x")),
            "fileTooManyColumns");

        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bomb)) {
            zip.putNextEntry(new ZipEntry("xl/workbook.xml"));
            zip.write(new byte[300_000]);
            zip.closeEntry();
        }
        refused(bomb.toByteArray(), "fileTooLarge");
    }

    /** POI reads zips with a more forgiving parser than the JDK; it must never see more than was counted. */
    @Test
    void theSizeLimitCannotBeSidesteppedByAZipThatTwoParsersReadDifferently() throws IOException {
        byte[] big = workbook(book -> {
            var sheet = book.createSheet("s");
            for (int r = 0; r < 3; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < 20; c++) {
                    row.createCell(c).setCellValue("x".repeat(400));
                }
            }
        });
        // Far over this reader's unpacked limit, which the plain file therefore meets.
        SpreadsheetReader strict = new SpreadsheetReader(3, 5_000);
        ByteArrayOutputStream marked = new ByteArrayOutputStream();
        marked.write(new byte[] {'P', 'K', '0', '0'});
        marked.write(big);
        ByteArrayOutputStream stored = new ByteArrayOutputStream();
        stored.write(storedEntryLyingAboutItsSize());
        stored.write(big);
        for (byte[] file : List.of(big, marked.toByteArray(), stored.toByteArray())) {
            assertThatThrownBy(() -> strict.read(file)).isInstanceOf(InvalidInputException.class);
        }
    }

    /** A local file header of a STORED entry that declares size 0 but a compressed size of 8. */
    private static byte[] storedEntryLyingAboutItsSize() {
        ByteBuffer header = ByteBuffer.allocate(30 + 1 + 8).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(0x04034b50).putShort((short) 20).putShort((short) 0).putShort((short) 0).putInt(0);
        header.putInt(0).putInt(8).putInt(0).putShort((short) 1).putShort((short) 0).put((byte) 'a').put(new byte[8]);
        return header.array();
    }
}
