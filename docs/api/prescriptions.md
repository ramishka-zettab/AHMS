# Prescriptions API

AHMS-116. The pharmacist types the doctor's paper prescription, checks it against the paper and saves it. A saved
prescription is never edited; one saved by mistake is marked "entered in error". Module page:
[M06](../modules/M06-prescriptions.md). Design: [plan](../superpowers/plans/2026-12-30-ahms-116-prescription-entry.md).

Every endpoint needs a **full** grant of the key shown; a limited grant is refused with 403. Base path
`/api/v1/prescriptions`.

| Endpoint | Needs | What it does |
|---|---|---|
| `GET /entry-data` | `prescription.enter` | today's visits, doctors, active medicines and the paper numbers entered today. No price, cost or billing state |
| `POST /visit-lookup` `{pid}` | `prescription.enter` | the patient with exactly this number and their latest 5 visits; 404 when unknown. Audited as `PATIENT_RECORD_VIEWED` |
| `POST /` | `prescription.enter` and `prescription.verify` | 201 `{id, rxNo, paperNo}` |
| `GET /queue?page=&size=` | `pharmacy.dispense` | prescriptions waiting to be dispensed, wholly or in part, oldest first: `{id, rxNo, tempNo, paperNo, pid, patientName, doctorId, doctorName, eventAt, hasPhoto}` |
| `GET /{id}` | `pharmacy.dispense` | `{header, status, errorReason, lines}`. Audited as `PRESCRIPTION_VIEWED` |
| `POST /{id}/entered-in-error` `{reason}` | `prescription.verify` | 204; 404 unknown; 409 unless it is `CHECKED` or `SENT_BACK` |
| `POST /{id}/photo` (multipart, part `file`) | `prescription.enter` | 204; 404 unknown; 409 when entered in error. See Photo |
| `POST /{id}/photo/link` | `pharmacy.dispense` | `{url, expiresAt}` for the newest photo, `Cache-Control: no-store`; 404 when there is none |
| `POST /{id}/dispensings` `{entryKey, checkedWithPrescriber}` | `pharmacy.dispense`, full, and write access to the counter (`PH`) | 201, see Dispensing |
| `POST /{id}/send-back` `{reasonCode}` | the same | 204; 404 unknown; 409 unless it is `CHECKED`; 400 unless the reason is an active code of `prescription_send_back_reason`. Audited as `PRESCRIPTION_SENT_BACK` |

`entry-data` is `{date, visits: [{visitId, visitNo, tokenNo, pid, patientName, doctorId}], doctors: [{doctorId, name,
title}], medicines: [{itemId, code, nameEn, nameSi, nameTa, unit, externalOnly}], paperNos: []}`. `doctors` are the
active ones and any who saw a patient today.

## Dispensing

Gives every waiting line that usable stock of the counter covers, from the earliest-expiring batches; expired and held
batches are never used. The dispensing, the stock movements and one charge a line are one transaction. A line without
enough stock waits (`PART_DISPENSED`) and can be dispensed later. Send a new `entryKey` for each attempt and the same
one to retry it.

The answer is `{dispensingId, status, lines: [{lineNo, lots: [{lotId, lotNo, expiryDate, qty}]}], waitingLines}`, with
`qty` in the unit stock is kept in. Audited as `PRESCRIPTION_DISPENSED`.

| Refusal | When |
|---|---|
| 400 `checkedWithPrescriber` `AllergyMatch` | a medicine about to be given matches a recorded allergy and it is not `true` |
| 400 `priceItemId` `NoPrice` | the visit is charged and a medicine has no selling price |
| 400 `qty` `NotWholeCents` | the visit is charged and quantity times price is not whole cents (rounding is not decided) |
| 400 `lines` `Digits` | the visit is charged and the quantity has more than 3 decimals in the unit the medicine is now sold in |
| 404 | no such prescription |
| 409 | not waiting, no line has enough stock, another posting took a picked batch first (try again), or the entry key belongs to another prescription |

A refusal dispenses nothing.

## Saving

```json
{ "entryKey": "<uuid made by the client>", "visitId": 1, "doctorId": 1,
  "paperNo": "P-000123", "noPaperNumber": false, "checked": true,
  "lines": [ { "itemId": 1, "dose": "10 ml", "frequencyCode": "TWICE_DAILY", "whenCode": "AFTER_MEALS",
               "days": 5, "qty": 100 } ] }
```

- The patient is the visit's. An inactive doctor or medicine is accepted.
- `lines`: 1 to 50. `itemId`, `dose` (at most 200 characters), `days` (a whole number above 0) and `qty` (above 0, at
  most 3 decimals) are required. `frequencyCode` and `whenCode` are optional codes of the lists `medicine_frequency`
  and `medicine_when`. The unit is the medicine's dispensed unit. The route is decided by the server: `EXTERNAL` for
  `EXTERNAL_ONLY` or an external-only medicine, else `ORAL`.
- `paperNo`: the number printed on the pad. Spaces and case are ignored, 3 to 6 digits with an optional `P` or `P-`,
  stored as `P-000123`. It is unique. A paper with no printed number needs `noPaperNumber: true`; the RX number is then
  written on the paper.
- `qty` in the base unit of stock must have at most 3 decimals, else 400 `lines[i].qty` `Digits`.
- `checked` must be `true`.
- Sending the same `entryKey` again returns what was saved, whatever else the request holds.
- A used paper number is `400 VALIDATION_FAILED` with field `paperNo` and key `validation.duplicatePaperNo`.
- Audit: `PRESCRIPTION_ENTERED` and `PRESCRIPTION_ENTERED_IN_ERROR` with ids, the RX number and the line count. Never a
  dose or a reason.

## Photo

The photo or scan of the paper is optional at saving: it is expected, and a prescription without one says so
(`hasPhoto: false`). It is added with a connection, never offline. PDF, JPEG or PNG, told from the first bytes, within
the setting `limits.document_max_size`; refusals are field `file` with `validation.NotEmpty`,
`validation.DocumentType` or `validation.DocumentTooLarge`. Another upload adds a photo and replaces none; the link
gives the newest and lasts `security.document_link_validity` minutes. It is not in the patient's document list. Audit:
`PRESCRIPTION_PHOTO_UPLOADED`, `PRESCRIPTION_PHOTO_LINK_ISSUED`, with ids, type and size; the upload also records the
file's SHA-256.

## Offline upload

Change type `pharmacy.prescription` ([sync-upload](sync-upload.md)), needing both grants above. Payload: the body above
plus `tempNumber` (`RX-<device>-0001`) and `pid` (a permanent number or a temporary `TMP-` one); `visitId` may be null,
and is then the patient's visit with `doctorId` on the hospital day of the entry's `eventAt`. The result's `entityId` is
the RX number, mapped to `tempNumber` ([temp-numbers](temp-numbers.md)).

| Refusal | When |
|---|---|
| `UNKNOWN_PATIENT` | no patient has the number |
| `VISIT_NOT_FOUND` | no such visit for this patient |
| `PAPER_NUMBER_USED` | another prescription holds the paper number (not a sync conflict) |
| `TEMP_NUMBER_REUSED` | the computer used this `tempNumber` for another prescription |
| `VALIDATION_FAILED` | anything malformed or unusable, including `checked` not true |
| `FORBIDDEN` | a grant is missing or limited |

The computer keeps `entry-data` as the pull snapshot `prescriptionEntry` ([sync-pull](sync-pull.md)).

**Accepted limit:** an entry for a patient whose visit is not on the server is refused and stays listed on the
computer's sync screen. AHMS-121 has to settle this before offline dispensing.
