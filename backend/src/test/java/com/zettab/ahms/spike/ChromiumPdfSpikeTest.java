package com.zettab.ahms.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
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
            "C:/Program Files/Microsoft/Edge/Application/msedge.exe",
            "C:/Program Files (x86)/Google/Chrome/Application/chrome.exe",
            "/usr/bin/chromium", "/usr/bin/chromium-browser", "/usr/bin/google-chrome"));
        for (String candidate : candidates) {
            try {
                Path path = Path.of(candidate);
                if (Files.isExecutable(path)) {
                    return path;
                }
            } catch (java.nio.file.InvalidPathException e) {
                // a malformed AHMS_CHROMIUM value means "no browser", so the test is skipped
            }
        }
        return null;
    }

    @Test
    void chromiumPrintsTheSameSampleToAnA4Pdf() throws Exception {
        Path browser = browser();
        assumeTrue(browser != null, "no Chromium-based browser found (set AHMS_CHROMIUM)");

        Path out = PdfSpikeTest.OUT;
        Files.createDirectories(out);
        Path fonts = Path.of(getClass().getResource("/pdf-spike/fonts/NotoSans-Regular.ttf").toURI()).getParent();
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
        Process p = null;
        try {
            List<String> cmd = new java.util.ArrayList<>(List.of(browser.toString(), "--headless=new", "--disable-gpu",
                "--no-pdf-header-footer", "--user-data-dir=" + profile, "--print-to-pdf=" + pdf));
            if ("root".equals(System.getProperty("user.name"))) {
                cmd.add("--no-sandbox");   // Chrome refuses to start as root otherwise (containers)
            }
            cmd.add(page.toAbsolutePath().toUri().toString());
            p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            waitUntilWritten(pdf, 60);
        } finally {
            if (p != null) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);   // headless Chrome outlives --print-to-pdf
                p.destroyForcibly();
                p.waitFor(10, TimeUnit.SECONDS);
            }
            deleteQuietly(profile);
        }

        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertThat(doc.getNumberOfPages()).isGreaterThanOrEqualTo(1);
            assertThat(doc.getPage(0).getMediaBox().getWidth()).isBetween(594f, 596f);
            BufferedImage image = new PDFRenderer(doc).renderImage(0, 4f, ImageType.RGB);
            ImageIO.write(image, "png", out.resolve("chromium.png").toFile());
            // Measured for ADR-0003 (not asserted: it describes the browser, it is not a requirement of ours).
            String plain = Normalizer.normalize(new PDFTextStripper().getText(doc).replace("\u200d", ""), Normalizer.Form.NFC);
            int si = 0;
            int ta = 0;
            for (String[] w : PdfSpikeTest.words()) {
                si += plain.contains(Normalizer.normalize(w[1].replace("\u200d", ""), Normalizer.Form.NFC)) ? 1 : 0;
                ta += plain.contains(Normalizer.normalize(w[2], Normalizer.Form.NFC)) ? 1 : 0;
            }
            Files.writeString(out.resolve("chromium-extraction.txt"), "sinhala " + si + "/20, tamil " + ta + "/20\n");
        }
    }

    /** Chrome creates the file before it has finished writing, so wait until the size stops changing. */
    private static void waitUntilWritten(Path pdf, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        long last = -1;
        while (System.nanoTime() < deadline) {
            long size = Files.exists(pdf) ? Files.size(pdf) : -1;
            if (size > 0 && size == last) {
                return;
            }
            last = size;
            Thread.sleep(400);
        }
        throw new AssertionError("browser did not finish writing " + pdf + " within " + seconds + " s");
    }

    private static void deleteQuietly(Path dir) {
        try (var tree = Files.walk(dir)) {
            tree.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        } catch (java.io.IOException | RuntimeException ignored) {
            // best effort: a leftover temp folder must not hide the real result
        }
    }
}
