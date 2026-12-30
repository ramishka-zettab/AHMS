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

    /** Text extraction also returns glyphs that are off the page, so this looks at the ink. */
    @Test
    void wrappedSinhalaWithAJoinerStaysInsideTheLabel() throws IOException {
        String medicine = "ත්\u200dරිඵලා චූර්ණ ".repeat(8).strip();
        Files.createDirectories(Path.of("target", "reports"));
        try (PDDocument doc = Loader.loadPDF(
                pdf.render(ReportLanguage.EN, label(medicine, "Kamal Perera"), WIDTH, HEIGHT))) {
            for (int page = 0; page < doc.getNumberOfPages(); page++) {
                var image = new PDFRenderer(doc).renderImage(page, 4f, ImageType.RGB);
                ImageIO.write(image, "png", Path.of("target", "reports", "label-long-" + page + ".png").toFile());
                for (int x = image.getWidth() - 20; x < image.getWidth(); x++) {
                    for (int y = 0; y < image.getHeight(); y++) {
                        assertThat(image.getRGB(x, y)).as("ink in the right margin at %s,%s", x, y).isEqualTo(-1);
                    }
                }
            }
        }
    }

    @Test
    void aFieldMayMixScriptsAndSymbols() throws IOException {
        String patient = "சுரேஷ் / පෙරේරා ½ µ";
        try (PDDocument doc = Loader.loadPDF(
                pdf.render(ReportLanguage.EN, label("තල තෙල් 500mg ¼", patient), WIDTH, HEIGHT))) {
            assertThat(text(doc)).contains(plain("පෙරේරා"), plain("சுரேஷ்"), "½", "µ", "500mg¼");
            // Text extracts even from an empty box, so also check that each script got a font that holds it.
            java.util.List<String> fonts = new java.util.ArrayList<>();
            for (COSName name : doc.getPage(0).getResources().getFontNames()) {
                fonts.add(doc.getPage(0).getResources().getFont(name).getName());
            }
            assertThat(fonts).anyMatch(f -> f.contains("Sinhala")).anyMatch(f -> f.contains("Tamil"));
        }
    }

    /** A line that mixes fonts is taller than one that does not, and JasperReports drops what does not fit. */
    @Test
    void noMixOfScriptsMakesALineDisappear() throws IOException {
        for (String mix : new String[] {"எள் ½", "தல ½", "எள் ¼", "எள் µ", "எள் Ǻ", "තල Ǻ", "තල தல Ǻ½µ Oil"}) {
            for (boolean asMedicine : new boolean[] {true, false}) {
                byte[] bytes = pdf.render(ReportLanguage.EN,
                    asMedicine ? label(mix, "Nimal") : label("Oil", mix), WIDTH, HEIGHT);
                try (PDDocument doc = Loader.loadPDF(bytes)) {
                    for (String word : mix.split(" ")) {
                        assertThat(text(doc)).as("%s as %s", mix, asMedicine ? "medicine" : "value").contains(plain(word));
                    }
                }
            }
        }
    }

    @Test
    void aCharacterNoFontHasIsRefusedRatherThanPrintedAsABox() {
        assertThatThrownBy(() -> pdf.render(ReportLanguage.EN, label("Oil \u4E2D", "Kamal Perera"), WIDTH, HEIGHT))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @EnumSource(ReportLanguage.class)
    void aShortLabelAtTheSmallestAcceptedHeightIsOneLabel(ReportLanguage language) throws IOException {
        try (PDDocument doc = Loader.loadPDF(
                pdf.render(language, label("Oil", "Nimal"), WIDTH, DispenseLabelPdf.MIN_HEIGHT))) {
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
        }
    }

    @Test
    void aLabelTooSmallForItsLinesIsRefused() {
        assertThatThrownBy(() -> pdf.render(ReportLanguage.EN, label("Oil", "Kamal Perera"), WIDTH, DispenseLabelPdf.MIN_HEIGHT - 1))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
