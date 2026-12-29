package com.zettab.ahms.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The sample report template in the three languages. Writes pages to target/reports for a human to look at. */
class ReportPdfTest {

    private static final Path OUT = Path.of("target", "reports");
    private static final String TEMPLATE = "reports/store-stock-movements.jrxml";

    private final ReportPdf pdf = new ReportPdf();

    private static List<ReportColumn> columns() {
        return List.of(ReportColumn.dateTime("time"), ReportColumn.text("store"), ReportColumn.text("itemCode"),
            ReportColumn.text("item"), ReportColumn.text("batch"), ReportColumn.text("movement"),
            ReportColumn.number("quantity"), ReportColumn.text("unit"));
    }

    private static String itemName(ReportLanguage language) {
        return switch (language) {
            case EN -> "Triphala churna";
            case SI -> "ත්‍රිඵලා චූර්ණ ඖෂධ ද්‍රව්‍ය";
            case TA -> "திரிபலா சூரணம் மருந்து";
        };
    }

    private static List<List<String>> rows(ReportLanguage language, int count) {
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(List.of("2030-03-10 10:00", "Store 1", "RM-" + i, itemName(language), "B" + i,
                ReportText.of(language).label("movement.RECEIPT"), "1,250.5", "G"));
        }
        return rows;
    }

    private static String plain(String s) {
        return Normalizer.normalize(s.replace("\u200d", "").replaceAll("\\s+", ""), Normalizer.Form.NFC);
    }

    @ParameterizedTest
    @EnumSource(ReportLanguage.class)
    void rendersTheLabelsAndValuesWithEmbeddedFonts(ReportLanguage language) throws IOException {
        ReportText text = ReportText.of(language);
        byte[] bytes = pdf.render(TEMPLATE, text, columns(), "Title", "Period", "Generated", rows(language, 60));

        Files.createDirectories(OUT);
        Files.write(OUT.resolve("sample-" + language.code() + ".pdf"), bytes);
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            ImageIO.write(new PDFRenderer(doc).renderImage(0, 2f, ImageType.RGB), "png",
                OUT.resolve("sample-" + language.code() + ".png").toFile());
            assertThat(doc.getNumberOfPages()).isGreaterThan(1);
            for (PDPage page : doc.getPages()) {
                for (COSName name : page.getResources().getFontNames()) {
                    PDFont font = page.getResources().getFont(name);
                    assertThat(font.isEmbedded()).as(font.getName()).isTrue();
                }
            }
            String content = plain(new PDFTextStripper().getText(doc));
            assertThat(content).contains(plain(itemName(language)), plain(text.label("column.quantity")),
                plain(text.label("movement.RECEIPT")), "RM-59", "1,250.5");
        }
    }

    @Test
    void aReportWithNoRowsStillHasItsHeadings() throws IOException {
        ReportText text = ReportText.of(ReportLanguage.EN);
        try (PDDocument doc = Loader.loadPDF(
                pdf.render(TEMPLATE, text, columns(), "Title", "Period", "Generated", List.of()))) {
            assertThat(new PDFTextStripper().getText(doc)).contains("Title", text.label("column.quantity"));
        }
    }
}
