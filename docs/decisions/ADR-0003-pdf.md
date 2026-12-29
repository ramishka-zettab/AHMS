# ADR-0003: PDF reporting for Sinhala and Tamil

- **Status:** Accepted (2026-12-29)
- **Jira:** AHMS-102 (spike), AHMS-224 (native-reader check and approval). Decisions: Q7 (translation sign-off by the hospital).
- **Date:** 2026-12-17
- **Approver:** Ramishka Madhushan, team lead (approved 2026-12-29)

## Context

Every printed document must work in English, Sinhala and Tamil. The plan lists Sinhala and Tamil PDF rendering in JasperReports as a known risk: Sinhala and Tamil letters join into conjuncts and take vowel signs on several sides, and a PDF library that does not shape them prints broken text. ADR-0001 chose JasperReports 7.0.8 but said PDF output was untested until this spike.

## What was tested

One A4 sample page built twice from the same data and the same Noto fonts (Regular and Bold of Noto Sans, Noto Sans Sinhala and Noto Sans Tamil, SIL Open Font License, files and licences in `backend/src/test/resources/pdf-spike/fonts/`):

- a header, a date, a patient name in each script, a 20-row table with an LKR column and a total;
- the table holds 20 words per language that cover the hard cases: Sinhala `ද්‍රව්‍ය`, `ස්ත්‍රී`, `ශ්‍රී`, `ක්ෂණික`, `සෞඛ්‍යය`, `ප්‍රශ්න`; Tamil `சௌக்கியம்`, `பொருள்`, `ஆயுர்வேதம்`, `பஞ்சகர்மா`, `மருத்துவமனை`. The word list is `words.tsv` (the Sinhala conjunct joiner U+200D is in the file).

| | Version |
|---|---|
| JasperReports (+ `jasperreports-pdf`, `jasperreports-jdt`) | 7.0.8 |
| Java | Temurin 21.0.13.1 on Windows 11 |
| PDFBox (used by the tests to render and read the PDFs) | 3.0.8 |
| Chromium | Google Chrome 159.0.8154.59, headless |

Fonts were downloaded from the `notofonts` GitHub releases (NotoSansSinhala v3.000, NotoSansTamil v2.004, NotoSans v2.015). GitHub publishes no checksums for them, so `fonts/SHA256SUMS` records what was observed on download and lets anyone detect a later change; it was not checked against a publisher.

## Results

| Check | JasperReports 7.0.8 | Headless Chromium |
|---|---|---|
| A4 page, fonts embedded | Yes (test asserts it) | Yes |
| Looks shaped correctly | Yes. All 40 words look the same as Chromium's, side by side (`compare-words-*.png`) | Reference (HarfBuzz) |
| Words come back on copy / search (PDFBox text extraction, 40 words) | **40 of 40** (test asserts it) | 31 of 40 (Sinhala 11/20, Tamil 20/20) |
| Extra install | None, pure Java | A Chromium or Chrome binary on every server |

"Looks the same" was judged by eye by the person who wrote the spike, comparing glyph shapes between two engines. It is not a language check.

## Options

| Option | Reason | Risk |
|---|---|---|
| **A. JasperReports 7.0.8 with embedded Noto fonts** | Shapes correctly in the test; matches the plan and ADR-0001; templates are `.jrxml` files; the text in the PDF can be copied and searched; no extra program on the server | Looks were only checked on Windows with Temurin 21 (on Linux only the automated test runs); paragraphs that wrap are not tested |
| B. HTML to PDF with headless Chromium | Also shapes correctly; templates are plain HTML and CSS | A browser on every server (size, updates, security patches); PDF text extraction of Sinhala was weaker; no Jasper tooling or data adapters (speed was not measured) |
| C. JasperReports 7.1.1 | Newer | Not tested here; ADR-0001 keeps the 7.0.x line |

## Decision

Use **option A**: JasperReports 7.0.8 with Noto Sans, Noto Sans Sinhala and Noto Sans Tamil (Regular and Bold) embedded, registered through a `jasperreports_extension.properties` and `fonts.xml` with `pdfEncoding=Identity-H` and `pdfEmbedded=true`, as in the spike. Chromium stays a documented fallback, not a dependency. The jar versions stay at test scope until the report framework (AHMS-146) moves them into the application.

## Consequences

- AHMS-146 can start from `sample-report.jrxml` and `fonts.xml`. AHMS-58 (`ahms-i18n-print` skill) can state the rule: embedded Noto fonts, one font family per script.
- Each text field uses one font. A field that mixes scripts needs its own handling (not tested).
- The three font families add about 2 MB to the repository.
- `jasperreports_extension.properties` and `fonts.xml` live in the test resources and apply to every test in the module. AHMS-146 must replace them with its own files under the application resources, not add a second `jasperreports_extension.properties` next to them.

## Native-reader check

On 2026-12-29 the team lead reported that native readers of Sinhala and Tamil had checked the words and found all of them correct (AHMS-224). The readers' names, the date of their check, per-word results and annotated screenshots were not recorded, so this repository holds the team lead's report and not the readers' own record.

Since AHMS-146 the jars are in the application and the fonts and the one AHMS `jasperreports_extension.properties` are in `backend/src/main/resources`; see [M13](../modules/M13-reports.md).

## Not verified (open)

1. **Hospital sign-off (Q7).** The hospital's approval of the translations is still open.
2. **Linux server.** `PdfSpikeTest` passes in CI on `ubuntu-latest` (fonts embedded, words extract back; seen on PR #87, 2026-12-29). How pages rendered on Linux look, and a real server, are not checked.
3. **Not tested:** wrapped paragraphs and line breaking, bold in Sinhala or Tamil, multi-page tables, mixed scripts in one field, PDF/A, speed and memory with large reports.
4. The Chromium test is skipped where no browser is found, so it is evidence for this spike, not a permanent CI gate.

## Evidence

In [`ADR-0003-pdf/`](ADR-0003-pdf/): [`native-reader-check-sheet.md`](ADR-0003-pdf/native-reader-check-sheet.md) (word list and sign-off, filled from the team lead's report), [`jasper.pdf`](ADR-0003-pdf/jasper.pdf), [`chromium.pdf`](ADR-0003-pdf/chromium.pdf), [`jasper-page.png`](ADR-0003-pdf/jasper-page.png), and the side-by-side images [`compare-words-1-10.png`](ADR-0003-pdf/compare-words-1-10.png) and [`compare-words-11-20.png`](ADR-0003-pdf/compare-words-11-20.png) (columns: JasperReports Sinhala, Chromium Sinhala, JasperReports Tamil, Chromium Tamil).

Tests in `backend/src/test/java/com/zettab/ahms/spike/`: `PdfSpikeTest` (asserts page, fonts, text and that all 40 words extract back) and `ChromiumPdfSpikeTest` (writes the Chromium extraction count to `target/pdf-spike/chromium-extraction.txt`, which gave `sinhala 11/20, tamil 20/20`).

The side-by-side images were cut out of the two page renders by a one-off script that is not in the repository, so they cannot be regenerated by a test. They are the basis of "looks the same", which is a by-eye judgement.
