package com.zettab.ahms.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.imageio.ImageIO;

import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperExportManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JRParameter;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.data.JRMapCollectionDataSource;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/**
 * AHMS-102 spike: can JasperReports print Sinhala and Tamil with embedded Noto fonts?
 * Writes target/pdf-spike/jasper.pdf for a human to look at (see ADR-0003).
 */
class PdfSpikeTest {

    static final Path OUT = Path.of("target", "pdf-spike");

    static List<String[]> words() throws Exception {
        List<String[]> rows = new ArrayList<>();
        try (InputStream in = PdfSpikeTest.class.getResourceAsStream("/pdf-spike/words.tsv")) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (!line.isBlank()) {
                    rows.add(line.split("\t", -1));
                }
            }
        }
        return rows;
    }

    @Test
    void jasperReportsProducesAnEmbeddedFontA4Pdf() throws Exception {
        Files.createDirectories(OUT);
        List<String[]> words = words();
        List<Map<String, ?>> data = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            Map<String, Object> row = new HashMap<>();
            row.put("no", i + 1);
            row.put("en", words.get(i)[0]);
            row.put("si", words.get(i)[1]);
            row.put("ta", words.get(i)[2]);
            row.put("amount", new BigDecimal("625.00"));
            data.add(row);
        }
        Map<String, Object> params = new HashMap<>();
        params.put(JRParameter.REPORT_LOCALE, Locale.ENGLISH);   // number format must not depend on the machine
        params.put("reportDate", "2026-12-17");
        params.put("patientEn", "Kamal Perera (sample)");
        params.put("patientSi", "කමල් පෙරේරා");
        params.put("patientTa", "சுரேஷ் குமாரசாமி");

        JasperReport report;
        try (InputStream in = getClass().getResourceAsStream("/pdf-spike/sample-report.jrxml")) {
            report = JasperCompileManager.compileReport(in);
        }
        JasperPrint print = JasperFillManager.fillReport(report, params, new JRMapCollectionDataSource(data));
        Path pdf = OUT.resolve("jasper.pdf");
        JasperExportManager.exportReportToPdfFile(print, pdf.toString());

        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            BufferedImage image = new PDFRenderer(doc).renderImage(0, 4f, ImageType.RGB);   // for the human check
            ImageIO.write(image, "png", OUT.resolve("jasper.png").toFile());
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
            PDPage page = doc.getPage(0);
            assertThat(page.getMediaBox().getWidth()).isEqualTo(595f);
            assertThat(page.getMediaBox().getHeight()).isEqualTo(842f);
            int fonts = 0;
            for (COSName name : page.getResources().getFontNames()) {
                PDFont font = page.getResources().getFont(name);
                assertThat(font.isEmbedded()).as("font %s embedded", font.getName()).isTrue();
                fonts++;
            }
            assertThat(fonts).isGreaterThanOrEqualTo(3);   // Latin, Sinhala, Tamil
            String text = new PDFTextStripper().getText(doc);
            assertThat(text)
                .contains("AHMS sample report")
                .contains("Date: 2026-12-17")
                .contains("12,500.00");   // 20 rows of 625.00
            // Copy, paste and search must give the words back (ignoring the joiner, which is invisible).
            String plain = Normalizer.normalize(text.replace("\u200d", ""), Normalizer.Form.NFC);
            for (String[] w : words) {
                assertThat(plain).as("Sinhala '%s' extracts back", w[0])
                    .contains(Normalizer.normalize(w[1].replace("\u200d", ""), Normalizer.Form.NFC));
                assertThat(plain).as("Tamil '%s' extracts back", w[0])
                    .contains(Normalizer.normalize(w[2], Normalizer.Form.NFC));
            }
        }
    }
}
