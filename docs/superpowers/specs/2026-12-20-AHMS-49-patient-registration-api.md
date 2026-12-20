# AHMS-49: Patient registration API (online and offline), spec

Jira: https://zettabv2.atlassian.net/browse/AHMS-49 · Branch `feature/AHMS-49-patient-registration-api` · Depends on
AHMS-46 (patient schema, V010), AHMS-149 (number sequences), AHMS-25 (temporary numbers), all merged.
Plan: [../plans/2026-12-20-AHMS-49-patient-registration-api.md](../plans/2026-12-20-AHMS-49-patient-registration-api.md)

## Sources read

- The Jira issue text, as passed to this run, and the AHMS-46 Jira comment: the database only checks that phone
  columns hold digits. The API checks the length against a setting, enforces the Q9 required fields, and checks that
  each lookup code exists in its reference list.
- `docs/hospital/hospital-questions.md`. Q8 (PID `PID{NNNNNN}`, offline `TMP-REC1-0001`) and Q9 (required fields,
  guardian for under 18) are both **Standard default**. The owner approved building on them on 2026-12-19; the hospital
  has not approved them yet.
- [PLAN] system plan (read). The offline row says registration works offline with a device number, "the permanent
  number is issued on upload, and the duplicate check runs then". Reception sees demographics. The plan has no SC1
  text, no field list and no phone format.
- [V10] prototype: **not read**, because the run was refused permission. [V9] was not needed.
- Code: `V010__patient_schema.sql`, `NumberSequenceService`, `SyncChangeHandler`, `SyncUploadService`, `TempNumbers`,
  `PostUploadCheck`, `DuplicateCheckService`, `ReferenceDataService`, `AuditService`, `GlobalExceptionHandler`,
  `R__core_permission_catalogue.sql`, `R__core_role_defaults.sql`, and the AHMS-25, AHMS-46 and AHMS-56 plans.

## Scope

1. `POST /api/v1/patients` runs full registration with the Q9 required fields.
2. `POST /api/v1/patients/quick` runs quick registration for walk-ins.
3. Offline registration uses the sync change type `patient.register`. It plugs into the existing
   `POST /api/v1/sync/upload` through a `SyncChangeHandler`. The handler issues the PID and records TMP → PID with
   `TempNumbers.map`. No new outbox is built.
4. Both paths audit the registration and need `patient.create`.
5. Admin-changeable rules go in a new table, `patient.registration_rule`: phone digit count and the age below which a
   guardian signs.
6. The duplicate check runs after registration. AHMS-56 and AHMS-25 left this hook for AHMS-49, and the [PLAN] offline
   row asks for it.

## Out of scope

- **Photo.** The schema has no photo column. A photo would be a `patient_document` file plus a `PHOTO` consent, which
  makes it a file upload: a separate concern that also needs `/security-review`. Neither endpoint accepts a photo.
- Editing or reading a patient, patient search, the settings screen for `registration_rule` (follow-up issue, as
  AHMS-247 is for `duplicate_rule`), the frontend form, the offline local store (AHMS-156), and the privacy notice
  wording (Q9, legal).
- An idempotency key on the online POST. Queued work goes through sync, which has its own key. An online double submit
  creates two records, and the duplicate check flags the pair for review.

## API contract

Both endpoints are guarded by `@PreAuthorize("hasPermission(null, 'patient.create')")`. Both answer
`201 {"id": <long>, "pid": "PID000123", "quickRegistered": false}`. Errors use the standard shape: 400
`VALIDATION_FAILED` with `fieldErrors`, 401 and 403. Error bodies never carry the rejected value.

Full registration body (`RegisterPatientRequest`):

```json
{ "titleCode": "MR", "firstName": "...", "lastName": "...", "sexCode": "MALE",
  "dateOfBirth": "1990-04-01", "ageYears": null, "nic": null,
  "language": "EN", "patientType": "PAYING", "referredByCode": null,
  "mobile": "0712345678", "otherPhone": null, "email": null, "address": "...", "cityCode": null,
  "emergencyContact": { "name": "...", "relationshipCode": "SPOUSE", "phone": "0712345679" },
  "allergyStatus": "RECORDED",
  "allergies": [ { "substance": "...", "allergyTypeCode": null, "severityCode": null, "reaction": null } ],
  "privacyNotice": { "signed": true, "signedBy": "PATIENT", "guardianName": null } }
```

Quick registration body (`QuickRegisterPatientRequest`): `titleCode?`, `firstName`, `lastName?`, `sexCode`,
`dateOfBirth` | `ageYears`, `mobile`, `language`, `patientType`, `privacyNotice`.

Offline change, sent through the existing sync upload: type `patient.register`, payload
`{"tempNumber": "TMP-REC1-0001", "quick": false, "registration": { <one of the two bodies above> }}`.
The result's `entityId` is the PID, so the device can swap its local copy.

## Validation rules

All rules run in one validator that both paths share, so the online and offline results are the same.

| Rule | Full | Quick | Source |
|---|---|---|---|
| `firstName` not blank, ≤ 200; `lastName` optional, not blank when given, ≤ 200 | yes | yes | Q9 "full name"; V010 columns |
| `sexCode` required, active code in `gender` | yes | yes | Q9; V010 |
| exactly one of `dateOfBirth` (not in the future) or `ageYears` (0..150). An age gives `date_of_birth` = registration date − age, with `dob_estimated = true` | yes | yes | Q9 "date of birth or age" |
| `mobile` required, digits only, exactly `PHONE_DIGITS` digits. `otherPhone` and the emergency contact phone follow the same rule when given | yes | yes | Q9 "phone"; AHMS-46 comment, "10 digits (format from settings)" |
| `address` not blank or `cityCode` given (at least one); `address` ≤ 500 | yes | no | Q9 "city or address" |
| `emergencyContact` required: name not blank ≤ 200, active `relationship` code, phone | yes | no | Q9 |
| `patientType` in `PAYING`, `NON_PAYING` | yes | yes | Q9; V010 CHECK |
| `language` in `EN`, `SI`, `TA` | yes | yes | Q9; V010 CHECK |
| `allergyStatus` is `NONE_KNOWN` (no allergies listed) or `RECORDED` (≥ 1 allergy, substance not blank ≤ 200). `NOT_RECORDED` is refused here | yes | n/a: stored as `NOT_RECORDED` | Q9 "allergy status"; Jira step 3; domain rule 11 |
| `privacyNotice.signed` is true; `signedBy` in `PATIENT`, `GUARDIAN`, `NEXT_OF_KIN`; `guardianName` required unless the signer is `PATIENT` | yes | yes | Q9; V010 `consent_signer_name` |
| age below `ADULT_AGE_YEARS` on the registration date requires `signedBy = GUARDIAN` | yes | yes | Q9 "guardian for under 18" |
| optional codes must be active items of their lists: `titleCode` (`title`), `referredByCode` (`referral_source`), `cityCode` (`city`), `allergyTypeCode` (`allergy_type`), `severityCode` (`allergy_severity`) | yes | `titleCode` only | AHMS-46 comment (no FK) |
| `nic` optional ≤ 20; `email` optional ≤ 254 and a valid email; `reaction` optional ≤ 500 | yes | no | V010 columns |

Message keys follow `validation.<code>`: `NotBlank`, `NotNull`, `Size`, `Pattern`, `PastOrPresent`, `Range`,
`OnlyOne`, `PhoneDigits`, `UnknownCode`, `GuardianRequired`, `AssertTrue`.

The registration date is "today" in the hospital calendar (`NumberSequenceService.HOSPITAL_ZONE`, Asia/Colombo). It
comes from the injected `Clock` when online and from the change's `eventAt` when offline.

## Settings used

There is no settings module yet (AHMS-144). AHMS-56 set the precedent for this gap: a module-owned rule table, seeded
insert-only by a repeatable script and read at runtime. This change follows it with `patient.registration_rule`
(`rule_key` PK, `value int > 0`):

- `PHONE_DIGITS` = 10. Source: Jira AHMS-46, "10 digits (format from settings)".
- `ADULT_AGE_YEARS` = 18. Source: Q9 standard default. The owner approved building on it; legal approval is pending.

A missing row is a configuration error (`IllegalStateException`). The code never guesses a value. Patterns beyond
"digits only" (for example a leading 0) are not specified, so they are not checked.

## Flows

**Online:**

1. Validate. Nothing is written before validation passes, so an invalid request consumes no PID.
2. `NumberSequenceService.next("PATIENT")`.
3. Insert the rows: `patient` (with `quick_registered`), `patient_contact`, `emergency_contact` (full only),
   `allergy` (`recorded_by` = user id, `recorded_at` = now), and `consent` (`PDPA`, `signed_at` = now).
4. Audit.
5. `DuplicateCheckService.checkPatient(id)`.

Steps 3 to 5 run in one transaction.

**Offline:** `PatientRegisterSyncHandler` (`patient.register`, needs `patient.create`, `remapsTempNumbers() = false`).

1. Parse the payload. A malformed payload becomes `InvalidInputException`, which the sync upload records as
   `REJECTED VALIDATION_FAILED`, so it never blocks the queue.
2. Validate and insert as online, inside the change's transaction. Times are `eventAt`; the audit row carries the
   device id.
3. `TempNumbers.map(deviceId, "PATIENT", tempNumber, pid, userId, ip)`.
4. Return the PID.

A refused change rolls back everything except the consumed PID number: a gap, never a repeat. A reused temporary number
is refused with `TEMP_NUMBER_REUSED` by `TempNumbers`. After commit, `PatientDuplicateUploadCheck` (a
`PostUploadCheck`) runs the duplicate check for `patient.register` changes.

## Permissions and data scope

- `patient.create` already exists. By default only RECEPTION holds it (`R__core_role_defaults.sql`; `IdentitySchemaIT`
  row `.F.......`). NURSE does not, so a nurse gets 403 and one `ACCESS_REFUSED` audit row online, and `FORBIDDEN`
  through sync. No grant changes.
- Registration is not store-scoped or ward-scoped (Reception sees demographics, per `docs/security/data-scope.md`). The
  response holds only the new record's id and PID.

## Audit

- `PATIENT_REGISTERED`, entity `patient`, entity id = patient id. Details:
  `{"pid", "quick": "true|false", "offline": "true|false"}`.
- Offline rows also set `deviceId`. `TEMP_NUMBER_MAPPED` (from `TempNumbers`) and `DUPLICATE_FLAGGED` are added by
  their own services.
- Details never hold names, phone numbers, NIC, address or allergy text.

## Acceptance criteria

| Jira step | Met by |
|---|---|
| 1. `POST /api/v1/patients` with the Q9 required fields → validation tests | `PatientRegistrationValidatorTest` (each rule), `PatientRegistrationIT` (201 and 400) |
| 2. PID from the number service; offline TMP → PID → online and offline tests | `PatientRegistrationIT.twoRegistrationsGetDifferentPids`, `PatientRegisterSyncIT` (mapping row, entityId = PID) |
| 3. Quick registration, allergy "Not recorded" → test | `PatientRegistrationIT.quickRegistrationStoresNotRecordedAllergyStatus`, offline quick in `PatientRegisterSyncIT` |
| 4. Audit; `patient.create`; nurse refused | audit assertions in both ITs; `nurseIsRefused` (403 and `ACCESS_REFUSED`), sync `FORBIDDEN` |
| Done: SC1, "Register a patient and generate a unique number", online and offline | the ITs above. They run in CI (Testcontainers); locally they are skipped (no Docker, no `AHMS_TEST_DB_URL`) |

## Open points (not blocking; for a human to confirm)

1. Quick registration also requires `patientType` and `language`. The database needs both (NOT NULL) and no default
   is approved. Q10 says reception picks paying or non-paying per visit. The Jira field list for quick registration
   does not name them.
2. Full registration refuses `allergyStatus = NOT_RECORDED`. Q9 requires an allergy status; only quick registration
   stores "Not recorded".
3. Under `ADULT_AGE_YEARS`, only `GUARDIAN` is accepted as the privacy notice signer, not `NEXT_OF_KIN`.
