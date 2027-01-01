# Temporary numbers and remapping

AHMS-25. Source: [PLAN] offline table; Q8 standard default (owner approved building on it, 2026-12-19; not yet approved by the hospital). Conflict C5 (AHMS-160) is still open: the temporary number carries the computer's short name, `TMP-REC1-0001`.

An offline computer cannot ask the server for the next PID or receipt number, so it makes its own temporary one, and the server swaps it for the permanent number when the change is uploaded.

## On the computer (frontend)
`frontend/src/core/offline/tempNumber.ts`: `createTempNumberGenerator(deviceShortName, counterStore)` gives `TMP-<DEVICE>-<count, at least 4 digits>` per document type; the count never repeats, also for two calls at once. A document type chooses its prefix and width with a `TempNumberSpec` (`PATIENT_TEMP_SPEC` is `TMP`, 4). Receipts use their own prefix with the device name, so two computers never clash. The device name has the same shape as the registered one (capital letters and digits, starting with a letter, up to 20).
The counter must survive a restart: the in-memory store is for tests, and `createIdbCounterStore()` (`counterStore.ts`, AHMS-156) keeps it on disk.

## On upload (backend)
1. The module's `SyncChangeHandler` for the registration (patient: AHMS-49) allocates the permanent number with `NumberSequenceService.next(...)` and calls `TempNumbers.map(deviceId, docType, tempNumber, permanentNumber, userId, ip)`. This is in the change's own transaction, so a refused change leaves no mapping. Saying the same mapping twice changes nothing; the same temporary number for a different permanent number is `REJECTED` with `TEMP_NUMBER_REUSED`.
2. For every later change from the same device, `SyncUploadService` replaces each string value of the payload that **equals** a mapped temporary number with the permanent one, before the module's handler sees it. A handler that registers the record and calls `TempNumbers.map` itself returns false from `remapsTempNumbers()`, so it sees its own temporary number as typed (otherwise a reused number could never be refused). Part of a longer text and field names are never changed. The mapping is per device, so another computer's identical number is left alone. The idempotency hash is taken from the payload as sent, so a repeated upload still matches.
**Held registrations (AHMS-273).** A registration that is [held for review](sync-upload.md#held-changes-ahms-273) has no permanent number yet. Its temporary number is stored on the held row (`SyncChangeHandler.ownTempNumber`; `patient.register` gives `tempNumber`), and a later change from the computer that uses it waits (held, or `WAITS_FOR_HELD_CHANGE`) instead of being refused, unless the number already has its permanent number or the same author's registration with it was refused.

3. After an applied change commits (not for a repeat), every `PostUploadCheck` bean is called with the device, change type, entity id and user. `PatientDuplicateUploadCheck` (AHMS-49) implements it for `patient.register`, running the duplicate check (AHMS-56). A check cannot undo the change; its exception is logged by class name and does not fail the upload or the next change.

Table `sync.temp_number_map` (`V013`): `device_id`, `doc_type`, `temp_number`, `permanent_number`, `mapped_by`, `mapped_at`, `reissued_at`, `reissued_by`; unique on `(device_id, temp_number)`. Identifiers only, no patient data. Audit rows: `TEMP_NUMBER_MAPPED`, `TEMP_NUMBER_REISSUED` (document type, temporary and permanent number).

**Prescriptions (AHMS-116).** `pharmacy.prescription` maps `RX-<device>-0001` to the RX number (document type `RX`) and returns false from `remapsTempNumbers()`. It follows a temporary patient number in `pid` itself with `TempNumbers.permanentOf`: this computer's mapping first, else another computer's when the number means one patient only.

## API (for the banner)
- `GET /api/v1/sync/temp-numbers?permanentNumber=PID000123` (needs a full `patient.view`; a limited grant gets 403, AHMS-30): the mappings whose printed documents are not yet reissued, `[ { id, deviceId, docType, tempNumber, permanentNumber, mappedAt, reissuedAt } ]`.
- `POST /api/v1/sync/temp-numbers/{id}/reissued` (needs `patient.create`): `204`; `404` unknown, `409` already marked. Audited.

## Screen
`frontend/src/modules/sync/TempNumberBanner.vue` takes `permanentNumber` and `canReissue`: "Registered offline as TMP-REC1-0001 ... the permanent number is PID000123", with a button to mark the documents reissued, in English, Sinhala and Tamil (the Sinhala and Tamil texts are drafts for the language reviewers, Q7). It shows nothing when no temporary number is waiting. It is not yet placed on a patient header: the patient screens do not exist.

## Not done here
- The visit and other handlers whose payloads carry the temporary number. (The `patient.register` handler is built: AHMS-49, see [patient-registration](patient-registration.md).)
- After an uploaded `patient.register`, the computer swaps the number for the PID in the author's local records (AHMS-156); entries still waiting are left for the server to swap.
- The same is done with the RX number after an uploaded `pharmacy.prescription` (AHMS-116).
- A temporary number inside free text or a composed string is not rewritten; payloads must carry the number as its own field.
