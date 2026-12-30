package com.zettab.ahms.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** AHMS-121: the medicine label. Writes the pages to target/reports for a human to look at. */
class DispenseLabelPdfTest {

    private static final int WIDTH = 216;
    private static final int HEIGHT = 144;

    private final DispenseLabelPdf pdf = new DispenseLabelPdf();

    private static DispenseLabel label(String medicine, String patient) {
        return new DispenseLabel(medicine, "5 g", "Twice a day", patient, "60 g", "CH-2402", "2031-05-31", "RX-000123");
    }

    private static String plain(String s) {
        return Normalizer.normalize(s.replace("\u200d", "").replaceAll("\\s+", ""), Normalizer.Form.NFC);
    }

    private static String text(PDDocument doc) throws IOException {
        for (PDPage page : doc.getPages()) {
            assertThat(page.getMediaBox().getWidth()).isEqualTo(WIDTH);
            assertThat(page.getMediaBox().getHeight()).isEqualTo(HEIGHT);
            for (COSName name : page.getResources().getFontNames()) {
                assertThat(page.getResources().getFont(name).isEmbedded()).isTrue();
            }
        }
        return plain(new PDFTextStripper().getText(doc));
    }

    @ParameterizedTest
    @EnumSource(ReportLanguage.class)
    void printsEveryFieldWithItsCaptionOnOneLabel(ReportLanguage language) throws IOException {
        ReportText words = ReportText.of(language);
        byte[] bytes = pdf.render(language, label("Triphala churna", "Kamal Perera"), WIDTH, HEIGHT);
        Files.createDirectories(Path.of("target", "reports"));
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            ImageIO.write(new PDFRenderer(doc).renderImage(0, 4f, ImageType.RGB), "png",
                Path.of("target", "reports", "label-" + language.code() + ".png").toFile());
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
            String content = text(doc);
            assertThat(content).contains(plain("Triphala churna"), plain("5 g"), plain("Twice a day"),
                plain("Kamal Perera"), plain("60 g"), "CH-2402", "2031-05-31", "RX-000123");
            for (String key : new String[] {"dose", "when", "patient", "quantity", "batch", "expiry", "rxNo"}) {
                assertThat(content).as(key).contains(plain(words.label("label." + key)));
            }
        }
    }

    @Test
    void aValueIsPrintedInTheFontOfItsOwnScript() throws IOException {
        String medicine = "ත්‍රිඵලා චූර්ණ";
        String patient = "சுரேஷ் குமார்";
        try (PDDocument doc = Loader.loadPDF(pdf.render(ReportLanguage.EN, label(medicine, patient), WIDTH, HEIGHT))) {
            assertThat(text(doc)).contains(plain(medicine), plain(patient));
        }
    }

    @Test
    void aLongNameRunsOnToAnotherLabelAndNothingIsCut() throws IOException {
        String medicine = "Mahanarayana taila with sesame oil and many other herbs ".repeat(6) + "END-OF-NAME";
        try (PDDocument doc = Loader.loadPDF(
                pdf.render(ReportLanguage.EN, label(medicine, "Kamal Perera"), WIDTH, HEIGHT))) {
            assertThat(doc.getNumberOfPages()).isGreaterThan(1);
            assertThat(text(doc)).contains("END-OF-NAME", "RX-000123");
        }
    }

    @Test
    void aValueThatWrapsDoesNotMoveLaterValuesAwayFromTheirCaptions() throws IOException {
        DispenseLabel label = new DispenseLabel("Triphala churna", "5 g",
            "In the morning and again at night after meals with warm water", "Kamal Perera", "60 g", "CH-2402",
            "2031-05-31", "RX-000123");
        try (PDDocument doc = Loader.loadPDF(pdf.render(ReportLanguage.EN, label, WIDTH, HEIGHT * 2))) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            assertThat(stripper.getText(doc).lines().map(DispenseLabelPdfTest::plain))
                .contains("PatientKamalPerera", "BatchCH-2402", "RxnoRX-000123");
        }
    }

    @Test
    void aLabelTooSmallForItsLinesIsRefused() {
        assertThatThrownBy(() -> pdf.render(ReportLanguage.EN, label("Oil", "Kamal Perera"), WIDTH, 40))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
