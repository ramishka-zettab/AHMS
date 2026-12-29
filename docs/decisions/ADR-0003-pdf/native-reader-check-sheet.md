# AHMS-224: native-reader check sheet for the ADR-0003 PDF words

For a native reader of Sinhala and of Tamil. **Result (2026-12-29):** the team lead reported that native readers confirmed all 20 words in both languages. The readers did not fill in this sheet: the per-word columns are blank, and only the sign-off block records that report. The words were chosen by the spike author (AHMS-102).

The words come from `backend/src/test/resources/pdf-spike/words.tsv` (the code points below are copied from that file; `U+200D` is the Sinhala conjunct joiner, which is invisible).

## What to open

1. `docs/decisions/ADR-0003-pdf/jasper.pdf`: the JasperReports PDF (the real candidate output). Zoom to 200% or more.
2. `docs/decisions/ADR-0003-pdf/compare-words-1-10.png` and `compare-words-11-20.png`: columns are JasperReports Sinhala, Chromium Sinhala, JasperReports Tamil, Chromium Tamil.

## What to check for each word

- **Spelling:** is this the right word for the English meaning (and the word a hospital would use)?
- **Conjuncts:** are joined letters drawn as one correct shape (for example `ද්‍රව්‍ය`, `ක්ෂණික`, `பஞ்சகர்மா`)? No letter left unjoined, no dotted circle, no box.
- **Vowel signs:** are signs before, above, below or around the letter in the right place and the right one (for example `සෞඛ්‍යය`, `சௌக்கியம்`)?
- **Verdict:** write OK, or Wrong with what is wrong and the correct form.

Please also note whether JasperReports (PDF) and Chromium differ for any word, and which one is right.

## How to record the result

Fill the Result column, save annotated screenshots of any wrong word under `docs/decisions/ADR-0003-pdf/` (for example `reader-sinhala-notes.png`), and fill in the reader block at the end. Then the AHMS-224 steps 2 and 3 can be completed (see `automation/needs-human.md`).


## Sinhala (20 words)

| # | English | Word | Code points | Jasper PDF correct? (OK / Wrong + note) | Chromium differs? |
|---|---|---|---|---|---|
| 1 | patient | රෝගියා | `U+0DBB U+0DDD U+0D9C U+0DD2 U+0DBA U+0DCF` |  |  |
| 2 | doctor | වෛද්‍ය | `U+0DC0 U+0DDB U+0DAF U+0DCA U+200D U+0DBA` |  |  |
| 3 | medicine | ඖෂධ | `U+0D96 U+0DC2 U+0DB0` |  |  |
| 4 | treatment | ප්‍රතිකාර | `U+0DB4 U+0DCA U+200D U+0DBB U+0DAD U+0DD2 U+0D9A U+0DCF U+0DBB` |  |  |
| 5 | Ayurveda | ආයුර්වේද | `U+0D86 U+0DBA U+0DD4 U+0DBB U+0DCA U+0DC0 U+0DDA U+0DAF` |  |  |
| 6 | Panchakarma | පංචකර්ම | `U+0DB4 U+0D82 U+0DA0 U+0D9A U+0DBB U+0DCA U+0DB8` |  |  |
| 7 | Sri Lanka | ශ්‍රී ලංකා | `U+0DC1 U+0DCA U+200D U+0DBB U+0DD3 U+0020 U+0DBD U+0D82 U+0D9A U+0DCF` |  |  |
| 8 | rupees | රුපියල් | `U+0DBB U+0DD4 U+0DB4 U+0DD2 U+0DBA U+0DBD U+0DCA` |  |  |
| 9 | payment / fee | ගෙවීම | `U+0D9C U+0DD9 U+0DC0 U+0DD3 U+0DB8` |  |  |
| 10 | bed | ඇඳ | `U+0D87 U+0DB3` |  |  |
| 11 | ward | වාට්ටුව | `U+0DC0 U+0DCF U+0DA7 U+0DCA U+0DA7 U+0DD4 U+0DC0` |  |  |
| 12 | hospital | රෝහල | `U+0DBB U+0DDD U+0DC4 U+0DBD` |  |  |
| 13 | consultation | උපදේශනය | `U+0D8B U+0DB4 U+0DAF U+0DDA U+0DC1 U+0DB1 U+0DBA` |  |  |
| 14 | question | ප්‍රශ්න | `U+0DB4 U+0DCA U+200D U+0DBB U+0DC1 U+0DCA U+0DB1` |  |  |
| 15 | material | ද්‍රව්‍ය | `U+0DAF U+0DCA U+200D U+0DBB U+0DC0 U+0DCA U+200D U+0DBA` |  |  |
| 16 | well-being | සෞඛ්‍යය | `U+0DC3 U+0DDE U+0D9B U+0DCA U+200D U+0DBA U+0DBA` |  |  |
| 17 | female | ස්ත්‍රී | `U+0DC3 U+0DCA U+0DAD U+0DCA U+200D U+0DBB U+0DD3` |  |  |
| 18 | urgent | ක්ෂණික | `U+0D9A U+0DCA U+0DC2 U+0DAB U+0DD2 U+0D9A` |  |  |
| 19 | approval | අනුමැතිය | `U+0D85 U+0DB1 U+0DD4 U+0DB8 U+0DD0 U+0DAD U+0DD2 U+0DBA` |  |  |
| 20 | male | පුරුෂ | `U+0DB4 U+0DD4 U+0DBB U+0DD4 U+0DC2` |  |  |

## Tamil (20 words)

| # | English | Word | Code points | Jasper PDF correct? (OK / Wrong + note) | Chromium differs? |
|---|---|---|---|---|---|
| 1 | patient | நோயாளி | `U+0BA8 U+0BCB U+0BAF U+0BBE U+0BB3 U+0BBF` |  |  |
| 2 | doctor | மருத்துவர் | `U+0BAE U+0BB0 U+0BC1 U+0BA4 U+0BCD U+0BA4 U+0BC1 U+0BB5 U+0BB0 U+0BCD` |  |  |
| 3 | medicine | மருந்து | `U+0BAE U+0BB0 U+0BC1 U+0BA8 U+0BCD U+0BA4 U+0BC1` |  |  |
| 4 | treatment | சிகிச்சை | `U+0B9A U+0BBF U+0B95 U+0BBF U+0B9A U+0BCD U+0B9A U+0BC8` |  |  |
| 5 | Ayurveda | ஆயுர்வேதம் | `U+0B86 U+0BAF U+0BC1 U+0BB0 U+0BCD U+0BB5 U+0BC7 U+0BA4 U+0BAE U+0BCD` |  |  |
| 6 | Panchakarma | பஞ்சகர்மா | `U+0BAA U+0B9E U+0BCD U+0B9A U+0B95 U+0BB0 U+0BCD U+0BAE U+0BBE` |  |  |
| 7 | Sri Lanka | இலங்கை | `U+0B87 U+0BB2 U+0B99 U+0BCD U+0B95 U+0BC8` |  |  |
| 8 | rupees | ரூபாய் | `U+0BB0 U+0BC2 U+0BAA U+0BBE U+0BAF U+0BCD` |  |  |
| 9 | payment / fee | கட்டணம் | `U+0B95 U+0B9F U+0BCD U+0B9F U+0BA3 U+0BAE U+0BCD` |  |  |
| 10 | bed | படுக்கை | `U+0BAA U+0B9F U+0BC1 U+0B95 U+0BCD U+0B95 U+0BC8` |  |  |
| 11 | ward | வார்டு | `U+0BB5 U+0BBE U+0BB0 U+0BCD U+0B9F U+0BC1` |  |  |
| 12 | hospital | மருத்துவமனை | `U+0BAE U+0BB0 U+0BC1 U+0BA4 U+0BCD U+0BA4 U+0BC1 U+0BB5 U+0BAE U+0BA9 U+0BC8` |  |  |
| 13 | consultation | ஆலோசனை | `U+0B86 U+0BB2 U+0BCB U+0B9A U+0BA9 U+0BC8` |  |  |
| 14 | question | கேள்வி | `U+0B95 U+0BC7 U+0BB3 U+0BCD U+0BB5 U+0BBF` |  |  |
| 15 | material | பொருள் | `U+0BAA U+0BCA U+0BB0 U+0BC1 U+0BB3 U+0BCD` |  |  |
| 16 | well-being | சௌக்கியம் | `U+0B9A U+0BCC U+0B95 U+0BCD U+0B95 U+0BBF U+0BAF U+0BAE U+0BCD` |  |  |
| 17 | female | பெண் | `U+0BAA U+0BC6 U+0BA3 U+0BCD` |  |  |
| 18 | urgent | அவசரம் | `U+0B85 U+0BB5 U+0B9A U+0BB0 U+0BAE U+0BCD` |  |  |
| 19 | approval | அனுமதி | `U+0B85 U+0BA9 U+0BC1 U+0BAE U+0BA4 U+0BBF` |  |  |
| 20 | male | ஆண் | `U+0B86 U+0BA3 U+0BCD` |  |  |


## Reader sign-off

| | Sinhala | Tamil |
|---|---|---|
| Reader name and role | not recorded | not recorded |
| Date | not recorded (reported 2026-12-29) | not recorded (reported 2026-12-29) |
| All 20 words confirmed correct (yes / no) | yes | yes |
| Wrong words and corrections | none reported | none reported |
| Screenshots saved as | none | none |

Team lead approval of ADR-0003 (name, date): Ramishka Madhushan, 2026-12-29
