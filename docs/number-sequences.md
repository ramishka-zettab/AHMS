# Number sequences

Source: AHMS-149 ([plan](superpowers/plans/2026-12-20-ahms-149-number-sequence-service.md)). Code: `com.zettab.ahms.numbering`. Table: `core.number_sequence` (`V011`), seed: `R__core_number_sequence.sql`.

Every readable number (patient, invoice, receipt, queue token, prescription pad) comes from `NumberSequenceService`. Nothing else may build one. "Numbers are permanent once issued": callers store the text they get, and nothing recomputes it.

## Use
```java
String patientNumber = numberSequence.next("PATIENT");
String temporary = numberSequence.next("PATIENT_TEMP", device.shortName()); // formats with {DEVICE}
```
`next` runs one statement that takes the row lock of the document type for a moment and commits at once, on a small connection pool of its own (4 connections, same database settings). Calling it inside your own transaction is fine and needs no care: it never asks the main pool for a second connection, so many callers inside transactions cannot starve each other. So parallel callers each get a different number, and a number stays used even if the caller's transaction rolls back (a gap is possible, a repeat is not). An unknown document type throws `IllegalArgumentException` (a programming error).

## Formats
Tokens: `{YYYY}` year, `{NNN…}` counter padded to the number of N (3 to 12; a bigger counter is never cut off), `{DEVICE}` the issuing computer's short name. Literal text may use letters, digits, `.`, `_`, `/`, `-` and space. Exactly one counter is required; at most 60 characters; a `YEARLY` format must contain `{YYYY}` (otherwise a new year would repeat numbers). Checked by `NumberFormat`.

Reset: `NEVER`, `YEARLY` or `DAILY`, in the hospital's calendar (`Asia/Colombo`). The reset rule is fixed when the row is created. A clock that moves back never restarts a period. The database blocks moving a counter back, deleting a row and changing the type or reset rule (trigger `number_sequence_protect`).

## Seeded document types
These are the standard defaults for Q8, Q11 and Q14 (project owner approved building on them, 2026-12-19; not approved by the hospital yet). The seed is insert-only, so an admin's edit to a format and every counter survive a re-run.

| Document type | Format | Reset | Source |
|---|---|---|---|
| `PATIENT` | `PID{NNNNNN}` | never | Q8 |
| `INVOICE` | `INV-{YYYY}-{NNNNNN}` | yearly | Q8 |
| `RECEIPT` | `RCP-{YYYY}-{NNNNNN}` | yearly | Q8 |
| `APPOINTMENT_TOKEN` | `A-{NNN}` | daily | Q11 |
| `WALKIN_TOKEN` | `W-{NNN}` | daily | Q11 |
| `PRESCRIPTION` | `P-{NNNNNN}` | never | Q14 |
| `VISIT` | `V-{YYYY}-{NNNNNN}` | yearly | project owner (AHMS-84) |
| `MEDICINE_CODE` | `MED-{NNN}` | never | prototype v10 (AHMS-80) |
| `TRANSFER` | `TR-{YYYY}-{NNNNNN}` | yearly | proposed (AHMS-105) |
| `RX` | `RX-{NNNNNN}` | never | proposed (AHMS-116) |
| `PACKAGE` | `PKS-{NNNNNN}` | never | `PKS-` from AHMS-53, the rest proposed |

`RX` numbers a saved prescription. `PRESCRIPTION` is the number printed on the paper pads, which the system only types
in; the two must not share a format. An offline computer uses `RX-<device>-<4 digits>` until the upload.

Admission, transfer, lot and batch numbers in the issue are proposals without a decided format. The module that needs one adds its document type to `R__core_number_sequence.sql` with its own format. Offline temporary numbers (`TMP-<device>-<4 digits>`) are AHMS-25.

## Admin API (needs `settings.edit`)
| Call | What it does |
|---|---|
| `GET /api/v1/admin/number-sequences` | every type with its format, last value and what the next number would be |
| `PUT /api/v1/admin/number-sequences/{docType}` `{ "format" }` | change the format for numbers issued from now on; audited as `NUMBER_FORMAT_CHANGED`; an invalid format is `400` with field `format` and key `validation.NumberFormat…` |
| `POST /api/v1/admin/number-sequences/{docType}/preview` `{ "format" }` | the next number with that format, nothing saved or used |

The screen for this exists at `/admin/number-sequences` (menu "Number formats", needs `settings.edit`; AHMS-246): it lists each document type with its format, reset rule, last value and next number, and edits a format with a live preview from the preview endpoint. The reset rule and the counter are shown but not editable. Server errors (`validation.NumberFormat…`) are shown translated in English, Sinhala and Tamil. AHMS-144 may later group it under settings.
