# Clinical history API (AHMS-112)

View-only: the doctor reads the history on screen and writes on paper (hospital Q17). There is no write endpoint.

## `GET /api/v1/patients/{id}/history`

| Parameter | Meaning |
|---|---|
| `type` | Optional, repeatable: `REGISTRATION`, `ALLERGY`, `VISIT`, `PRESCRIPTION`, `DISPENSING`, `ADMISSION`, `TREATMENT`. None means all. Anything else is `400` |
| `page`, `size` | [Paging](conventions.md#paging) |

Returns a page of events, newest first:

```json
{ "items": [ { "type": "VISIT", "occurredAt": "2026-02-01T04:00:00Z", "reference": "V-2026-000001", "sourceId": 12,
    "details": { "doctorId": "3", "doctorName": "Sample Doctor", "visitType": "PAYING", "status": "COMPLETED", "source": "WALK_IN" } } ],
  "page": 0, "size": 20, "totalItems": 1, "totalPages": 1 }
```

A key of `details` with no value is left out. `REGISTRATION` is dated when the privacy notice was signed, which for an offline registration is when it happened, not when it was uploaded.

| Type | `reference` | `details` | From |
|---|---|---|---|
| `REGISTRATION` | PID | `quickRegistered`, `referredByCode` | patient |
| `ALLERGY` | none | `substance`, `allergyTypeCode`, `severityCode`, `reaction`, `state` (`ACTIVE`, `INACTIVE`, `ENTERED_IN_ERROR`) | patient |
| `VISIT` | visit number | `doctorId`, `doctorName` (the account's name, added by AHMS-139), `visitType`, `status`, `source` | opd |
| `PRESCRIPTION` | paper number, else RX number | `doctorName`, `rxNo`; per line `medicineN`, `doseN`, `frequencyN`, `whenN`, `daysN`, `qtyN`, `unitN`. `frequencyN`, `whenN` and `unitN` are the English labels, retired items included, with `…Si` and `…Ta` keys when the item has those; `prescriptionState` (`ENTERED_IN_ERROR`) and `errorReason` when so | prescription |

`DISPENSING`, `ADMISSION` and `TREATMENT` are accepted and return nothing until their modules add a source.

"No known allergies" and "allergies not recorded" are not events: read `allergyStatus` from the [patient profile](patient-records.md).

## Screen (AHMS-139)

`/patients/{id}/history` (`consultation.view`, needs the server): the timeline with a type filter and paging, the patient's allergies on top, and no entry field. It is opened from the patient profile and from a row of the doctor's queue. **Print history** reads the patient again and every page of the filtered timeline (nothing prints if either fails, or if the session is locked) and prints it with the browser, in the language on screen; names and clinical text are printed as typed. Each page read is audited as a view; there is no separate print audit row.

## Who may read it

A **full** `consultation.view` grant and a **full** `patient.view` grant. Of the default roles only the Doctor has both. Reception, Nurse, Therapist, Pharmacist, Cashier and Admin get `403` (audited as `ACCESS_REFUSED`). A limited grant sees nothing until its narrowing rule exists (nurse: own ward, needs admissions; therapist: own sessions).

The response never holds money, payment or billing state (a `BILLED` visit shows as `COMPLETED`) or stock.

## Audit

Every successful call writes `PATIENT_RECORD_VIEWED` on the patient, with `view=history` and the types asked for. No names or clinical text.

## Adding events from another module

Declare a Spring bean that implements `com.zettab.ahms.patient.history.PatientHistorySource`:

- `types()`: the event types it can return.
- `events(patientId)`: all of that patient's events, in any order.

The history service merges, sorts, filters, pages and audits. A source reads only its own module's tables, returns no money, payment state or stock levels, keeps corrected and voided records with their state in `details`, and does not check permissions. A new event type is a new value of `HistoryEventType`. `opd/VisitHistorySource` is the example.
