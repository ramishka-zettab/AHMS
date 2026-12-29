package com.zettab.ahms.pharmacy.catalogue;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFRelation;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Turns an uploaded CSV or XLSX file into rows of text, within fixed limits. The file is read in memory and never
 * stored. Anything it cannot read safely refuses the whole file; formulas are only marked, never evaluated.
 */
@Component
class SpreadsheetReader {

    static final int MAX_COLUMNS = 30;
    static final int MAX_CELL_LENGTH = 500;
    private static final int MAX_ZIP_ENTRIES = 100;
    /** The longest number format a spreadsheet program allows. */
    private static final int MAX_FORMAT_LENGTH = 255;
    /** In a number format: quoted text, a [locale or colour] tag, or an escaped character. */
    private static final Pattern NOT_DATE_PARTS = Pattern.compile("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\.");
    /** d or dd; ddd and dddd are the name of the weekday. */
    private static final Pattern DAY_OF_MONTH = Pattern.compile("(?<!d)d{1,2}(?!d)");
    /** A real workbook nests about a dozen elements deep. */
    private static final int MAX_XML_DEPTH = 64;
    /** A shared string, a row and a cell. POI and this reader redo work, and keep copies, for each one nested. */
    private static final Set<String> NEVER_NESTED = Set.of("si", "row", "c");
    private static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /**
     * {@code error}: a spreadsheet error value such as #N/A, which is not something anyone typed. {@code date}: a
     * number the spreadsheet shows as a date or time, so what was typed may not be what the file holds.
     * {@code reformatted}: a number that may be shown otherwise than it is stored, as "000123" or "2E+10".
     */
    record Cell(String text, boolean formula, boolean error, boolean date, boolean reformatted) {
        static final Cell EMPTY = new Cell("", false, false, false, false);
    }

    /** Whether a number format shows a date or time, and then whether it shows the day and the year. */
    private enum DateKind { NONE, PARTIAL, FULL }

    /** A spreadsheet shows no more digits than this of a number with no format of its own. */
    private static final int MAX_SHOWN_DIGITS = 11;

    /** {@code number} is the row number a spreadsheet shows, so a rejected row can be found. */
    record Row(int number, List<Cell> cells, boolean hidden) {
        Cell cell(int column) {
            return column < cells.size() ? cells.get(column) : Cell.EMPTY;
        }
    }

    private final int maxRows;
    private final long maxUnpackedBytes;

    SpreadsheetReader(@Value("${ahms.catalogue.import.max-rows}") int maxRows,
            @Value("${ahms.catalogue.import.max-unpacked-bytes}") long maxUnpackedBytes) {
        this.maxRows = maxRows;
        this.maxUnpackedBytes = maxUnpackedBytes;
    }

    /** The non-empty rows; the first one is the header. */
    List<Row> read(byte[] file) {
        boolean zip = file.length > 3 && file[0] == 'P' && file[1] == 'K';
        List<Row> rows = zip ? xlsx(file) : csv(file);
        if (rows.isEmpty()) {
            throw refused("fileEmpty");
        }
        return rows;
    }

    private static InvalidInputException refused(String reason) {
        return new InvalidInputException(List.of(FieldIssue.of("file", reason)));
    }

    private void add(List<Row> rows, int number, List<Cell> cells, boolean hidden) {
        if (cells.stream().allMatch(c -> c.text().isBlank() && !c.formula())) {
            return;
        }
        if (rows.size() > maxRows) {
            throw refused("fileTooManyRows");
        }
        rows.add(new Row(number, List.copyOf(cells), hidden));
    }

    // --- CSV: comma separated, UTF-8, fields may be quoted.

    private List<Row> csv(byte[] file) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(file)).toString();
        } catch (CharacterCodingException e) {
            throw refused("fileEncoding");
        }
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        // A binary file (an old .xls, an image) is not text even where it happens to decode.
        if (text.indexOf('\0') >= 0) {
            throw refused("fileType");
        }
        List<Row> rows = new ArrayList<>();
        List<Cell> cells = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        int line = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c != '"') {
                    append(field, c);
                } else if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    append(field, '"');
                    i++;
                } else {
                    quoted = false;
                }
            } else if (c == '"' && field.isEmpty()) {
                quoted = true;
            } else if (c == ',') {
                endField(cells, field);
            } else if (c == '\n') {
                endField(cells, field);
                add(rows, line++, cells, false);
                cells.clear();
            } else if (c != '\r') {
                append(field, c);
            }
        }
        if (quoted) {
            throw refused("fileFormat");
        }
        endField(cells, field);
        add(rows, line, cells, false);
        return rows;
    }

    private static void append(StringBuilder field, char c) {
        if (field.length() >= MAX_CELL_LENGTH) {
            throw refused("fileCellTooLong");
        }
        field.append(c);
    }

    private static void endField(List<Cell> cells, StringBuilder field) {
        if (cells.size() >= MAX_COLUMNS) {
            throw refused("fileTooManyColumns");
        }
        cells.add(new Cell(field.toString(), false, false, false, false));
        field.setLength(0);
    }

    // --- XLSX

    private List<Row> xlsx(byte[] file) {
        try (OPCPackage pack = OPCPackage.open(new ByteArrayInputStream(repacked(file)))) {
            XSSFReader reader = new XSSFReader(pack);
            List<String> visible = new ArrayList<>();
            boolean[] from1904 = new boolean[1];
            try (InputStream workbook = reader.getWorkbookData()) {
                parse(workbook, new DefaultHandler() {
                    @Override
                    public void startElement(String uri, String local, String name, Attributes attributes) {
                        if (local.equals("workbookPr")) {
                            String epoch = attributes.getValue("date1904");
                            from1904[0] = "1".equals(epoch) || "true".equals(epoch);
                        }
                        String state = attributes.getValue("state");
                        if (local.equals("sheet") && (state == null || state.equals("visible"))) {
                            visible.add(attributes.getValue(RELATIONSHIPS, "id"));
                        }
                    }
                });
            }
            if (visible.size() != 1) {
                throw refused("fileSheets");
            }
            // POI reads these whole by itself, so their shape is checked before it does.
            for (XSSFRelation relation : List.of(XSSFRelation.SHARED_STRINGS, XSSFRelation.STYLES)) {
                for (PackagePart part : pack.getPartsByContentType(relation.getContentType())) {
                    try (InputStream xml = part.getInputStream()) {
                        parse(xml, new DefaultHandler());
                    }
                }
            }
            SheetHandler handler = new SheetHandler(new ReadOnlySharedStringsTable(pack), reader.getStylesTable(),
                from1904[0]);
            try (InputStream sheet = reader.getSheet(visible.get(0))) {
                parse(sheet, handler);
            }
            return handler.rows;
        } catch (InvalidInputException e) {
            throw e;
        } catch (Exception e) {
            // Encrypted, damaged, not a workbook, or refused by POI's own zip and XML protection.
            throw refused("fileFormat");
        }
    }

    /**
     * The same workbook, rebuilt from what was actually unpacked within the limits. POI gets this and never the
     * upload: its zip parser reads some crafted files differently from the one that counts, so it could otherwise
     * unpack far more than was checked.
     */
    private byte[] repacked(byte[] file) {
        long total = 0;
        int entries = 0;
        byte[] buffer = new byte[8192];
        ByteArrayOutputStream clean = new ByteArrayOutputStream();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file));
                ZipOutputStream out = new ZipOutputStream(clean)) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++entries > MAX_ZIP_ENTRIES) {
                    throw refused("fileTooLarge");
                }
                out.putNextEntry(new ZipEntry(entry.getName()));
                for (int n = zip.read(buffer); n >= 0; n = zip.read(buffer)) {
                    total += n;
                    if (total > maxUnpackedBytes) {
                        throw refused("fileTooLarge");
                    }
                    out.write(buffer, 0, n);
                }
                out.closeEntry();
            }
        } catch (IOException | IllegalArgumentException e) {
            // Damaged, encrypted, a repeated entry name, or a name that is not valid text.
            throw refused("fileFormat");
        }
        return clean.toByteArray();
    }

    private static void parse(InputStream xml, DefaultHandler handler) throws Exception {
        // POI's reader refuses document type declarations and external entities.
        XMLReader parser = XMLHelper.newXMLReader();
        parser.setContentHandler(new Shape(handler));
        parser.parse(new InputSource(xml));
    }

    /** Passes a document on to its handler, refusing one nested as no spreadsheet program writes it. */
    private static final class Shape extends DefaultHandler {

        private final DefaultHandler target;
        private final Set<String> open = new HashSet<>();
        private int depth;

        Shape(DefaultHandler target) {
            this.target = target;
        }

        @Override
        public void startElement(String uri, String local, String name, Attributes attributes) throws SAXException {
            if (++depth > MAX_XML_DEPTH || NEVER_NESTED.contains(local) && !open.add(local)) {
                throw refused("fileFormat");
            }
            target.startElement(uri, local, name, attributes);
        }

        @Override
        public void characters(char[] chars, int start, int length) throws SAXException {
            target.characters(chars, start, length);
        }

        @Override
        public void endElement(String uri, String local, String name) throws SAXException {
            depth--;
            open.remove(local);
            target.endElement(uri, local, name);
        }
    }

    private final class SheetHandler extends DefaultHandler {

        final List<Row> rows = new ArrayList<>();
        private final ReadOnlySharedStringsTable strings;
        /** POI decodes a shared string on every request for it, so each is asked for once. */
        private final Map<Integer, String> decoded = new HashMap<>();
        private final List<Cell> cells = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private int rowNumber;
        private boolean rowHidden;
        private int column = -1;
        private String type;
        private boolean formula;
        private boolean reading;

        private final StylesTable styles;
        private final boolean from1904;
        private String style;
        private final Map<String, Boolean> plainStyles = new HashMap<>();
        /** Per style, so a file cannot make each of its cells pay for reading a format again. */
        private final Map<String, DateKind> dateStyles = new HashMap<>();

        SheetHandler(ReadOnlySharedStringsTable strings, StylesTable styles, boolean from1904) {
            this.strings = strings;
            this.styles = styles;
            this.from1904 = from1904;
        }

        @Override
        public void startElement(String uri, String local, String name, Attributes attributes) {
            switch (local) {
                case "row" -> {
                    String r = attributes.getValue("r");
                    rowNumber = r == null ? rowNumber + 1 : Integer.parseInt(r);
                    // Hidden by hand or by a filter.
                    String hidden = attributes.getValue("hidden");
                    rowHidden = "1".equals(hidden) || "true".equals(hidden);
                    cells.clear();
                    column = -1;
                }
                case "c" -> {
                    String ref = attributes.getValue("r");
                    int next = ref == null ? column + 1 : columnOf(ref);
                    // In order, as every spreadsheet writes them: cells written over each other would pass all limits.
                    if (next <= column) {
                        throw refused("fileFormat");
                    }
                    column = next;
                    type = attributes.getValue("t");
                    style = attributes.getValue("s");
                    formula = false;
                    text.setLength(0);
                }
                case "f" -> formula = true;
                case "v", "t" -> reading = true;
                default -> { }
            }
        }

        @Override
        public void characters(char[] chars, int start, int length) throws SAXException {
            if (reading) {
                if (text.length() + length > MAX_CELL_LENGTH) {
                    throw refused("fileCellTooLong");
                }
                text.append(chars, start, length);
            }
        }

        @Override
        public void endElement(String uri, String local, String name) {
            switch (local) {
                case "v", "t" -> reading = false;
                case "c" -> put();
                case "row" -> add(rows, rowNumber, cells, rowHidden);
                default -> { }
            }
        }

        private void put() {
            String value = value();
            if (value.isEmpty() && !formula) {
                return;
            }
            if (column >= MAX_COLUMNS) {
                throw refused("fileTooManyColumns");
            }
            while (cells.size() <= column) {
                cells.add(Cell.EMPTY);
            }
            boolean numeric = type == null || type.equals("n");
            cells.set(column, new Cell(value, formula, "e".equals(type),
                numeric && dateKind(style) != DateKind.NONE,
                numeric && !shownAsStored(value)));
        }

        private String value() {
            String raw = text.toString();
            if (raw.isEmpty()) {
                return "";
            }
            if ("s".equals(type)) {
                String shared = decoded.computeIfAbsent(Integer.parseInt(raw),
                    index -> strings.getItemAt(index).getString());
                if (shared.length() > MAX_CELL_LENGTH) {
                    throw refused("fileCellTooLong");
                }
                return shared;
            }
            if ("b".equals(type)) {
                return raw.equals("1") ? "YES" : "NO";
            }
            if (type == null || type.equals("n")) {
                // Stored as a binary double: 15 significant digits is what the spreadsheet shows.
                BigDecimal number = new BigDecimal(raw).round(new MathContext(15)).stripTrailingZeros();
                if (Math.abs((long) number.scale()) > 20) {
                    throw refused("fileFormat");
                }
                String date = asDate(number);
                return date == null ? number.toPlainString() : date;
            }
            return raw;
        }

        /**
         * A spreadsheet stores a date as a day count: only its format says so. A format without the day or the year
         * means the program filled that part in by itself, so it is not taken. Null when not a date.
         */
        private String asDate(BigDecimal number) {
            if (number.compareTo(BigDecimal.ONE) < 0 || dateKind(style) != DateKind.FULL) {
                return null;
            }
            LocalDateTime at = DateUtil.getLocalDateTime(number.doubleValue(), from1904);
            return at == null ? null : at.toLocalDate().toString();
        }

        /** General or Text format, and short enough not to be shown in scientific notation. */
        private boolean shownAsStored(String number) {
            if (number.chars().filter(Character::isDigit).count() > MAX_SHOWN_DIGITS) {
                return false;
            }
            if (style == null || styles == null) {
                return true;
            }
            return plainStyles.computeIfAbsent(style, index -> {
                var cellStyle = styles.getStyleAt(Integer.parseInt(index));
                String format = cellStyle == null ? null : cellStyle.getDataFormatString();
                return format == null || format.equals("@") || format.equalsIgnoreCase("General");
            });
        }

        private DateKind dateKind(String index) {
            return index == null || styles == null ? DateKind.NONE
                : dateStyles.computeIfAbsent(index, this::readDateKind);
        }

        private DateKind readDateKind(String index) {
            XSSFCellStyle cellStyle = styles.getStyleAt(Integer.parseInt(index));
            if (cellStyle == null) {
                return DateKind.NONE;
            }
            String format = cellStyle.getDataFormatString();
            if (format == null || format.length() > MAX_FORMAT_LENGTH
                    || !DateUtil.isADateFormat(cellStyle.getDataFormat(), format)) {
                return DateKind.NONE;
            }
            String shown = NOT_DATE_PARTS.matcher(format.toLowerCase(Locale.ROOT)).replaceAll("");
            return DAY_OF_MONTH.matcher(shown).find() && shown.indexOf('y') >= 0 ? DateKind.FULL : DateKind.PARTIAL;
        }

        private static int columnOf(String reference) {
            int column = 0;
            for (int i = 0; i < reference.length() && Character.isLetter(reference.charAt(i)); i++) {
                column = Math.min(column * 26 + Character.toUpperCase(reference.charAt(i)) - 'A' + 1, 10_000);
            }
            return column - 1;
        }
    }
}
