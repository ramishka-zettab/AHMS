# AHMS-102 Sinhala and Tamil PDF spike: plan

Spike, 2 pd. Output: a decision (ADR-0003) backed by a working sample, not product code.

## Design (agreed in the session)
- Compare two renderers on the same sample page and the same Noto fonts: JasperReports 7.0.8 (the plan's choice) and headless Chromium (the fallback in the ticket).
- Test scope only. Nothing is added to the running application; AHMS-146 decides how the framework is built.
- Candidate words (20 per language) are the spike author's choice, picked for hard conjuncts and vowel signs. The native-reader step stays open in the ADR because no reader was available.
- Not chosen: installing a Chromium dependency in the app (size and patching cost), and JasperReports 7.1.1 (ADR-0001 keeps 7.0.x).

## Steps
1. Add test-scope jars (JasperReports 7.0.8, jdt, pdf; PDFBox 3.0.8) and the fonts → verify: `./mvnw test` resolves and compiles.
2. `PdfSpikeTest`: build the sample page, assert A4, embedded fonts, header text, total, and that all 40 words extract back → verify: test passes, page rendered to PNG and looked at.
3. `ChromiumPdfSpikeTest`: same page as HTML, printed by a headless browser; skipped when none is found → verify: PDF and PNG produced, no browser processes left over.
4. Compare the two renders side by side, word by word → verify: `compare-words-*.png`.
5. Write `docs/decisions/ADR-0003-pdf.md` → verify: the ADR states what was and was not verified.

## What changed from the plan
- The first run of the Chromium test passed and failed on alternate runs. Cause: headless Chrome stays alive after printing and a new launch with the same profile folder handed over to it. Fixed with a fresh profile folder per run, waiting for the PDF file, and stopping the browser process tree; the earlier leftover processes were stopped by hand.
- The first side-by-side image was misaligned (off by one row and different column widths), so it was thrown away and rebuilt with fixed table columns.
- Text extraction (copy and search) was added as a measured check after noticing PDFBox warnings; it turned out to favour JasperReports.
- The test was written before any code existed to fail against, so there was no red step; it only proves the page, fonts and text. Shaping is judged by looking at the render.
- Review round 1 (PR #21) found: the money format depended on the machine's locale (proved: the test failed under `de_DE`, fixed with an explicit English report locale); the Chromium test slept a fixed 500 ms instead of waiting for the file to stop growing; fonts were found by a relative path; a temp folder could leak; the ADR linked its evidence wrongly and quoted a Chromium figure no test produced. All fixed. A CRLF finding did not apply: `.gitattributes` forces LF.
