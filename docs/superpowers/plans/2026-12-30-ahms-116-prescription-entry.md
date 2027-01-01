# AHMS-116: paper prescription entry and check

Issue: AHMS-116. Claude artifacts were not readable; built from the issue and the repo.

## Decisions

- Q13, Q14, C6 standard defaults (not yet approved by the hospital): the pharmacist types and ticks the check; photo optional; `P-` + 3 to 6 digits, normalised, unique; with no printed number the system number is written on the paper.
- Owner, 2026-12-30: with `prescription.enter` the screen shows name, PID and token of today's visits, plus an exact-PID lookup. No name search. Record in `docs/security/data-scope.md`.
- Owner, 2026-12-30: a saved prescription is never edited. It can be marked "entered in error" with a reason, which frees the paper number.
- Accepted limit: an upload for a patient whose visit is not on the server is refused and stays listed on `/sync`. AHMS-121 must settle this before offline dispensing.
- Split: PR 1 backend, PR 2 screen + offline + SC3, PR 3 history + photo (a prescription photo stays out of the general patient document list).

## Design

Module `com.zettab.ahms.prescription`, tables in schema `clinical`, API `/api/v1/prescriptions`. Other modules are used through their services only.

### `V051__clinical_prescription.sql` (planned as V048, see "What changed from the plan")

`clinical.prescription`: `id` identity; `entry_key uuid` unique (client-made, makes retries safe); `rx_no varchar(60)` unique; `paper_no varchar(8)` null, `~ '^P-[0-9]{6}$'`; `patient_id`, `visit_id`, `doctor_id` not null FKs (`patient.patient`, `opd.visit`, `opd.doctor_profile`), indexed, patient copied from the visit; `status varchar(20)` default `CHECKED`, in (`CHECKED`,`ENTERED_IN_ERROR`); `event_at`, `entered_at`, `entered_by`, `checked_at`, `checked_by` not null; `error_reason varchar(500)`, `error_at`, `error_by` all set exactly when `ENTERED_IN_ERROR`; `created_at default now()` (never set in code); `lock_version`.
Partial unique index `prescription_paper_no_key (paper_no) where status <> 'ENTERED_IN_ERROR'`.

`clinical.prescription_line`: `prescription_id`, `line_no` (unique together); `item_id` FK `pharmacy.item`; `dose varchar(200)` not blank; `frequency_code`, `when_code` `varchar(49)` null; `route` in (`ORAL`,`EXTERNAL`), `when_code = 'EXTERNAL_ONLY'` implies `EXTERNAL`; `days int > 0`; `qty numeric(12,3) > 0`, not NaN; `unit_code varchar(49)` (the item's dispensed unit at save).

Triggers: `prescription_protect` refuses DELETE/TRUNCATE and any UPDATE except `CHECKED` to `ENTERED_IN_ERROR` with the error columns and `lock_version`. `prescription_line_protect` refuses UPDATE/DELETE/TRUNCATE, and INSERT unless the parent's `created_at = now()`.
So an unchecked prescription cannot exist and checked lines cannot change. AHMS-121 locks the row `FOR UPDATE`, requires `CHECKED`, and replaces the protect trigger to allow its own transitions.

Seeds: number sequence `('RX','Prescription number','RX-{NNNNNN}','NEVER')` (the existing `PRESCRIPTION` = `P-{NNNNNN}` is NOT used: it would clash with the pads). Reference lists (proposed): `medicine_frequency` ONCE_DAILY, TWICE_DAILY, THREE_TIMES_DAILY, FOUR_TIMES_DAILY, AS_NEEDED; `medicine_when` BEFORE_MEALS, AFTER_MEALS, WITH_MEALS, AT_BEDTIME, EXTERNAL_ONLY ("External use only").

### Rules

- Paper number: strip spaces, uppercase, `^P-?\d{3,6}$`, left-pad to 6. No printed number needs an explicit `noPaperNumber` flag; blank alone is an error.
- Each line needs medicine, dose, days, qty (max 3 decimals). Frequency and when optional. 1 to 50 lines.
- Route derived on the server: EXTERNAL if `when = EXTERNAL_ONLY` or the item is external only.
- `checked` must be true.
- Medicine must exist with a form; doctor profile must exist; inactive ones are accepted.

### API (one permission per endpoint; a limited grant is refused)

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /entry-data` | `prescription.enter` | `{date, visits[{visitId,visitNo,tokenNo,pid,patientName,doctorId}], doctors[{doctorId,name,title}], medicines[{itemId,code,nameEn,nameSi,nameTa,unit,externalOnly}], paperNos[]}` (today). No price, cost or billing state |
| `POST /visit-lookup {pid}` | `prescription.enter` | exact PID; name + up to 5 latest visits; 404; audit `PATIENT_RECORD_VIEWED` |
| `POST /` | `prescription.enter`; service also requires full `prescription.verify` | 201 `{id,rxNo,paperNo}`; same `entryKey` returns the existing one. Duplicate paper number: 400 field issue `paperNo`/`duplicatePaperNo` (not 409). Use `ON CONFLICT DO NOTHING RETURNING id` |
| `GET /queue` | `pharmacy.dispense` | CHECKED, oldest first, `PageResult`; headers with rxNo, tempNo, paperNo, patient, doctor |
| `GET /{id}` | `pharmacy.dispense` | header + lines; audit `PRESCRIPTION_VIEWED` |
| `POST /{id}/entered-in-error {reason}` | `prescription.verify` | 409 unless CHECKED |

Audit `PRESCRIPTION_ENTERED`, `PRESCRIPTION_ENTERED_IN_ERROR`: ids, rx number, line count only. No new permission keys.

### Offline

- Snapshot `prescriptionEntry` = the `/entry-data` object; null without full `prescription.enter`.
- Change type `pharmacy.prescription`, payload `{entryKey,tempNumber,visitId|null,pid,doctorId,paperNo|null,noPaperNumber,checked,lines[]}`.
- Temp number `RX-<DEVICE>-0001` (`createTempNumberGenerator`, `{prefix:'RX',width:4}`); the server issues the RX number and records `TempNumbers.map`.
- Duplicate paper number on upload: refused `PAPER_NUMBER_USED` (not a sync conflict).
- `visitId` null: find the visit by patient, doctor and the event's hospital day; a foreign `TMP-` patient number goes through `TempNumbers.permanentOf`; else `UNKNOWN_PATIENT` / `VISIT_NOT_FOUND`.
- Handler: `remapsTempNumbers()` true, `ownTempNumber` null; add the type to `RETURNS_PERMANENT_NUMBER` in `frontend/src/core/offline/uploader.ts` (PR 2).

### Screen `/pharmacy/prescriptions` (PR 2)

Menu `prescriptions` before `pharmacy`, `prescription.enter`, works offline (call the API when online, queue on offline or unanswered, as `WalkInPage.vue`; `kickUpload()` on mount and after each online save). Offline banner; header card (patient of today, or exact PID; doctor, default the visit's; paper number with fixed `P-`; "no printed number" box); line cards that stack at 768 px; "Checked every line against the paper", which clears on any line edit, add or remove; Save disabled until valid and checked; after saving show RX and paper numbers, and "Write {number} on the paper" when there is none. A "ready to dispense" list with "Entered in error" (online, `pharmacy.dispense`). `entryKey` is renewed on any form edit.

## Steps

Each step: failing test, then code.

### PR 1 (backend), branch `feature/AHMS-116-prescription-entry`

1. Schema and seeds (`V051`, `R__core_number_sequence.sql`, `R__core_reference_data.sql`) → `PrescriptionSchemaIT`: one test per constraint and trigger, paper number free after entered in error, seeds present.
2. `PaperNumber` → `PaperNumberTest`.
3. `VisitService.get/latestOf/on`, `CatalogueService.prescribable()` (no prices), `TempNumbers.permanentOf/temporaryOf` → a test each in the existing ITs. Reuse `WalkInService.today`, `DoctorProfileService.list`, `PatientRecordService.names/idOfPid`.
4. Controller, service, DTOs → `PrescriptionIT`: 401/403/limited/missing verify; required fields and checked; external route; duplicate paper number (also typed differently, and concurrent); repeated `entryKey`; patient from visit; queue order; audit without clinical text; no price in entry-data; entered in error. Plus `EndpointGuardArchTest`, `PermissionKeysExistIT`.
5. `PrescriptionSyncHandler` (model `WalkInSyncHandler`), `PrescriptionEntrySnapshot` (model `DoctorsSyncSnapshot`) → `PrescriptionSyncIT` (model `WalkInSyncIT`): applied once and replayed, keeps `event_at`, temp mapped, online-then-queued gives one, `PAPER_NUMBER_USED` does not block later changes, typed PID, foreign TMP, `VISIT_NOT_FOUND`, malformed payload is not a 500, unchecked refused, snapshot null without the key.
6. `CHANGELOG.md`, new `docs/api/prescriptions.md`, `docs/modules/M06-prescriptions.md`; update `docs/database.md`, `docs/number-sequences.md`, `docs/reference-data.md`, `docs/security/data-scope.md`, `docs/api/sync-pull.md`, `docs/api/temp-numbers.md`. Full `./mvnw verify`.

### PR 2 (screen, offline, SC3)

7. `frontend/src/modules/prescriptions/{api.ts,offlinePrescription.ts}`, uploader → unit tests.
8. `PrescriptionEntryPage.vue`, `PrescriptionLines.vue` → page tests (model `OfflineWalkIn.test.ts`).
9. Router, menu, `roles.test.ts`, en/si/ta, glossary → lint, test, build.
10. SC3 test in `frontend/offline-e2e/sc3.test.mjs`, `docs/testing/sc3-offline-manual.md`, browser check.

### PR 3 (history, photo)

11. `PrescriptionHistorySource` (model `VisitHistorySource`) and `PatientHistoryPage.vue` → `PrescriptionHistoryIT`.
12. Optional photo via AHMS-63 document storage with a prescription kind hidden from the general list → `PrescriptionPhotoIT`, page test, `/security-review`.

The Jira issue moves to Done after the last PR merges.

## What changed from the plan (PR 1)

- The sync handler returns **false** from `remapsTempNumbers()`, not true. It maps its own temporary number, and the `SyncChangeHandler` contract says such a handler must see it as typed; with true, a reused number would be rewritten to the earlier RX number instead of refused. The handler follows a temporary patient number with `TempNumbers.permanentOf` instead.
- Signatures: `permanentOf(deviceId, docType, temp)`, `temporaryOf(docType, numbers)` (one query per page), `VisitService.on(patientId, day)`, and `CatalogueService.medicines(ids)` besides `prescribable()`.
- `entry-data` lists active doctors plus any inactive one who saw a patient today.
- `days` and `qty` are decimals in the request, so that a fraction of a day is refused rather than cut off.
- The migration is `V051__clinical_prescription.sql`, not V048: on `dev`, AHMS-73 took `V048` and another change took `V049` while this was being built, and `V050` is held by open PR #155.

## What changed from the plan (PR 2)

- "Checked every line against the paper" also clears when the patient, the paper number or "no printed number"
  changes, not only when a line does (review round 1).
- From the browser check: the ready list is read again after any upload and has a "Try again" button; the saved card
  stops saying it will be sent once it was, and says instead when the entry was refused or held for approval, or uploading stopped; a refused save scrolls to the paper number or to the message.
- Saving on the screen also needs `prescription.verify`, as the server does; without it the screen says so.
- A typed PID without a connection takes the patient's visit of today when the computer holds it, else `visitId` is
  null. The patient's name is shown when the computer holds the patient, so that a mistyped number is noticed.
- A paper number still waiting to upload is blocked online too; the day's stored paper numbers only offline, because
  "entered in error" frees a number before the next pull.
- The ready list has three columns (number, patient, action): with six, the action was out of sight at 768 px.
- The page scrolls to the top after saving and on "Next prescription", or the message could be above the screen.
- `medicine_frequency`, `medicine_when` and unit labels show in English in Sinhala and Tamil: the seed has no other
  labels, and an admin adds them under Reference data.
- The browser check used headless Chrome at 768 px driven by a script, not the Claude in Chrome extension.

## What changed from the plan (PR 3)

- Owner, 2026-12-30 (AHMS-190), made the photo kept rather than optional; owner, 2027-01-02, set the rule: it is
  expected but never blocks saving, and a prescription without one says so.
- The photo has its own table, `clinical.prescription_photo` (`V062`; `V056` to `V061` are held by open PRs), instead of
  a kind of patient document: nothing then has to hide it from the general list.
- "No photo yet" shows on the saved card and the ready list. A prescription that leaves the list (AHMS-121) needs its
  own place to show it.

