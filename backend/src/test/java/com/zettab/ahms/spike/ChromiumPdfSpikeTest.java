package com.zettab.ahms.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;

/**
 * AHMS-102 spike, fallback path: the same sample as HTML printed by headless Chromium (HarfBuzz shaping).
 * Skipped when no Chrome/Chromium/Edge is found; set AHMS_CHROMIUM to a browser executable to override.
 */
class ChromiumPdfSpikeTest {

    static Path browser() {
        List<String> candidates = new java.util.ArrayList<>();
        String env = System.getenv("AHMS_CHROMIUM");
        if (env != null && !env.isBlank()) {
            candidates.add(env);
        }
        candidates.addAll(List.of(
            "C:/Program Files/Google/Chrome/Application/chrome.exe",
            "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe",
            "/usr/bin/chromium", "/usr/bin/chromium-browser", "/usr/bin/google-chrome"));
        return candidates.stream().map(Path::of).filter(Files::isExecutable).findFirst().orElse(null);
    }

    @Test
    void chromiumPrintsTheSameSampleToAnA4Pdf() throws Exception {
        Path browser = browser();
        assumeTrue(browser != null, "no Chromium-based browser found (set AHMS_CHROMIUM)");

        Path out = PdfSpikeTest.OUT;
        Files.createDirectories(out);
        Path fonts = Path.of("src", "test", "resources", "pdf-spike", "fonts").toAbsolutePath();
        StringBuilder rows = new StringBuilder();
        int n = 0;
        for (String[] w : PdfSpikeTest.words()) {
            rows.append("<tr><td class=n>").append(++n).append("</td><td>").append(w[0])
                .append("</td><td class=si>").append(w[1]).append("</td><td class=ta>").append(w[2])
                .append("</td><td class=r>625.00</td></tr>\n");
        }
        String html = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><style>
            @font-face{font-family:'Noto Sans';src:url('%1$s/NotoSans-Regular.ttf')}
            @font-face{font-family:'Noto Sans';font-weight:bold;src:url('%1$s/NotoSans-Bold.ttf')}
            @font-face{font-family:'Noto Sans Sinhala';src:url('%1$s/NotoSansSinhala-Regular.ttf')}
            @font-face{font-family:'Noto Sans Tamil';src:url('%1$s/NotoSansTamil-Regular.ttf')}
            @page{size:A4;margin:40pt}
            body{font-family:'Noto Sans';font-size:10pt;margin:0}
            h1{font-size:18pt;margin:0 0 4pt}
            .si{font-family:'Noto Sans Sinhala';font-size:12pt} .ta{font-family:'Noto Sans Tamil';font-size:12pt}
            table{border-collapse:collapse;table-layout:fixed;width:515pt} td,th{height:26pt;padding:0;text-align:left;overflow:hidden}
            td.n,th.n,td.r,th.r{text-align:right} td.n,th.n{padding-right:10pt} .name{font-size:13pt}
            </style></head><body>
            <h1>AHMS sample report (PDF spike, AHMS-102)</h1><div>Date: 2026-12-17</div>
            <p><b>Patient (English)</b> Kamal Perera (sample)<br>
            <b>Patient (Sinhala)</b> <span class="si name">කමල් පෙරේරා</span><br>
            <b>Patient (Tamil)</b> <span class="ta name">சுரேஷ் குமாரசாமி</span></p>
            <table><colgroup><col style="width:40pt"><col style="width:115pt"><col style="width:120pt"><col style="width:135pt"><col style="width:105pt"></colgroup><tr><th class=n>No</th><th>English</th><th>Sinhala</th><th>Tamil</th><th class=r>Amount (LKR)</th></tr>
            %2$s</table><p style="text-align:right"><b>Total (LKR) 12,500.00</b></p></body></html>
            """.formatted(fonts.toUri(), rows);
        Path page = out.resolve("chromium.html");
        Files.writeString(page, html, StandardCharsets.UTF_8);
        Path pdf = out.resolve("chromium.pdf").toAbsolutePath();
        Files.deleteIfExists(pdf);

        // A fresh profile per run: a browser left over from an earlier run would otherwise take the job and exit.
        Path profile = Files.createTempDirectory("ahms-chromium-");
        Process p = new ProcessBuilder(browser.toString(), "--headless=new", "--disable-gpu", "--no-pdf-header-footer",
            "--user-data-dir=" + profile, "--print-to-pdf=" + pdf, page.toAbsolutePath().toUri().toString())
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (!Files.exists(pdf) && System.nanoTime() < deadline) {
                Thread.sleep(200);
            }
            assertThat(pdf).as("browser wrote the PDF").exists();
            Thread.sleep(500);   // let the browser finish writing
        } finally {
            p.descendants().forEach(ProcessHandle::destroyForcibly);   // headless Chrome outlives --print-to-pdf
            p.destroyForcibly();
            p.waitFor(10, TimeUnit.SECONDS);
            try (var tree = Files.walk(profile)) {
                tree.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());   // best effort
            }
        }

        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertThat(doc.getNumberOfPages()).isGreaterThanOrEqualTo(1);
            assertThat(doc.getPage(0).getMediaBox().getWidth()).isBetween(594f, 596f);
            BufferedImage image = new PDFRenderer(doc).renderImage(0, 4f, ImageType.RGB);
            ImageIO.write(image, "png", out.resolve("chromium.png").toFile());
        }
    }
}
