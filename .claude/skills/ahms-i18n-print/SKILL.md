---
name: ahms-i18n-print
description: Use when adding or changing any label, message or locale key in AHMS, or a PDF, Jasper report, receipt, token slip, label or day-end print, including when asked to leave Sinhala and Tamil for later
---

# AHMS languages and print

Everything the system writes is in English, Sinhala and Tamil. What people type is stored and printed exactly as typed.

## Hard rules

1. **All three languages in the same change.** Add the key to `frontend/src/locales/en.json`, `si.json` and `ta.json`, with Sinhala text in Sinhala script and Tamil in Tamil script.
2. **English copied into `si.json` or `ta.json` is not a translation.** `locales.test.ts` fails a `si` or `ta` value with none of its own script, but it cannot see English mixed into a translated sentence. "Translations later", "demo in an hour" and "just a label" change nothing: write a draft now and report it as unreviewed. Wording is reviewed by the hospital's responsible person (Q7, AHMS-37), not skipped until then.
3. **Clinical free text is never translated**, by machine or by you: notes, prescriptions, diagnoses, allergy text, reasons typed by staff. Nor are patient names and addresses.
4. **Errors and statuses come as message keys or codes**, translated here. **Admin-managed lists are not locale keys:** reference data arrives as `{en, si, ta}` labels; show it with `useReferenceList` (`modules/reference-data/`) and never copy its items into the locale files. Some server text (role descriptions) is English only today.

## Keys

`module.screen.element`, in camelCase: `roomCleaning.log.title`, `roomCleaning.log.save`. Server codes end the key: `registration.patientType.PAYING`. Menu labels are `menu.<name>`; shared messages are under `validation.`, `error.` and `shell.`. Older keys such as `roles.title` have two parts; leave them.

## Writing the text

- Use the word in [docs/i18n/glossary.md](../../../docs/i18n/glossary.md); if the term is new, add a row there.
- Keep `{placeholders}` identical in all three. Braces meant literally are quoted, as in `{'{NNN}'}` (see `validation.NumberFormatCounter`).
- Do not build sentences from pieces; Sinhala and Tamil put words in another order. Use one key with placeholders.
- Keep the zero-width joiner (U+200D) that Sinhala conjuncts such as ශ්‍රී need. Do not strip or "clean" it, in files, code or the database.
- Keep product codes, `PID`, `trace ID` and language buttons (`EN`, `සිං`, `தமி`) as they are.

Check with `npx vitest run src/locales` (same keys, no empty text, same placeholders, own script), then read the `si.json` and `ta.json` diff yourself for English. A value that is rightly Latin (an abbreviation or symbol) is added by key to `latinOnly` in `locales.test.ts`; never add a key there to put off a translation.

## Printing

Browser print is used for the queue token slip (`modules/queue/TokenTicket.vue`); its labels are ordinary locale keys. Documents made on the server are to use JasperReports 7.0.8. Its jars are still `test` scope in `backend/pom.xml`, so main code cannot use it until AHMS-146 moves them. As tested in [ADR-0003](../../../docs/decisions/ADR-0003-pdf.md) (**Proposed**: no native reader has checked the output, AHMS-224). Start from the spike in `backend/src/test/resources/pdf-spike/` (`sample-report.jrxml`, `fonts.xml`).

| Rule | Why |
|---|---|
| `fontName` on every text element: `Noto Sans`, `Noto Sans Sinhala` or `Noto Sans Tamil` | The default font prints no Sinhala or Tamil |
| One script per field; pick the font by the language of the value | A field has one font; mixed scripts are untested |
| Fonts come from the repo's `fonts.xml`: `Identity-H`, `pdfEmbedded=true`, Regular and Bold | The PDF must look the same on any computer |
| Never an operating system font | The server does not have yours |
| Money is `BigDecimal` with pattern `#,##0.00`; dates are shown in Asia/Colombo | Same as the screens |
| Fixed labels come from message keys or bundles in three languages, not `staticText` | The spike's English `staticText` headings are test content; do not copy them. Bundles are not tried yet (AHMS-146) |
| One AHMS `jasperreports_extension.properties` in our resources (the Jasper jars ship their own) | AHMS-146 replaces the spike's test one, not adds a second |

On Linux, `PdfSpikeTest` runs and passes in CI (`ubuntu-latest`: fonts embedded, words extract back); how the Linux pages look was not checked. Wrapped paragraphs, bold Sinhala or Tamil and multi-page tables are **not verified**. A print change that relies on them needs its own test and a rendered page to look at. Copy `PdfSpikeTest`: fonts embedded, and the words extract back.

Printed pages hold patient data: they are filtered by the same permission and scope as the screen.
