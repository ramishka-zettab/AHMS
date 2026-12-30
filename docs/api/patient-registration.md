# Patient registration API

AHMS-49 (SC1, "Register a patient and generate a unique number", online and offline). Sources: Jira AHMS-49, Q8 and Q9
standard defaults (owner approved building on them, 2026-12-19; not yet approved by the hospital). Full detail:
[spec](../superpowers/specs/2026-12-20-AHMS-49-patient-registration-api.md).

## Endpoints

All three endpoints here need `patient.create` (by default only RECEPTION holds it; a nurse gets 403 and an `ACCESS_REFUSED` audit row).

| Method and path | Body | Answer |
|---|---|---|
| `POST /api/v1/patients` | `RegisterPatientRequest` (full) | `201 {"id", "pid", "quickRegistered": false}` |
| `GET /api/v1/patients/privacy-notice` | | `200 {"version", "approved", "text": {"en", "si", "ta"}}` |
| `POST /api/v1/patients/quick` | `QuickRegisterPatientRequest` (walk-in) | `201 {"id", "pid", "quickRegistered": true}` |

Errors: `400 VALIDATION_FAILED` with `fieldErrors` (`field` is the JSON path, for example `emergencyContact.phone`;
`messageKey` is `validation.<code>`), 401, 403. Error bodies never carry the value that was sent. An invalid request
writes nothing and consumes no PID.

Full body fields: `titleCode?`, `firstName`, `lastName?`, `sexCode`, `dateOfBirth` or `ageYears`, `nic?`, `language`
(`EN|SI|TA`), `patientType` (`PAYING|NON_PAYING`), `referredByCode?`, `mobile`, `otherPhone?`, `email?`, `address`
and/or `cityCode`, `emergencyContact {name, relationshipCode, phone}`, `allergyStatus` (`NONE_KNOWN|RECORDED`),
`allergies[] {substance, allergyTypeCode?, severityCode?, reaction?}`, `privacyNotice {signed, signedBy, guardianName?,
guardianRelationshipCode?, noticeVersion?, photoConsent?, researchConsent?}`.

Quick body fields: `titleCode?`, `firstName`, `lastName?`, `sexCode`, `dateOfBirth` or `ageYears`, `mobile`,
`language`, `patientType`, `privacyNotice`. Allergy status is stored as `NOT_RECORDED`.

## Rules

- Exactly one of `dateOfBirth` (not in the future) or `ageYears` (0 to 150). An age stores an estimated date of birth.
- Phones are digits only, exactly `PHONE_DIGITS` long.
- A signer other than `PATIENT` also needs `guardianRelationshipCode` (the `relationship` list).
- `noticeVersion` is the version the signer was shown; an unknown one is refused. Without it an online registration
  records the version in force, and an offline one records none. An offline entry without it may also leave out
  `guardianRelationshipCode`, so that entries queued before AHMS-68 still upload.
- The privacy notice, and each of photo and research consent that is given, is one `patient.consent` row with the
  signer, the staff member and the notice version. A consent not given writes no row.
- Under `ADULT_AGE_YEARS` on the registration date (hospital calendar), the privacy notice must be signed by a
  `GUARDIAN`; any signer other than `PATIENT` needs `guardianName`.
- Every lookup code must be an active item of its reference list: `title`, `gender`, `referral_source`, `city`,
  `relationship`, `allergy_type`, `allergy_severity`.
- `RECORDED` needs at least one allergy; `NONE_KNOWN` allows none.

## Settings

`patient.registration_rule` (V014), read on every registration: `PHONE_DIGITS` (10, from AHMS-46) and
`ADULT_AGE_YEARS` (18, Q9 default). A missing row is a configuration error. No settings screen yet.

## Offline

Sync change type `patient.register` through `POST /api/v1/sync/upload`, payload
`{"tempNumber": "TMP-...", "quick": false, "registration": { full or quick body }}`. The server validates as online,
issues the PID, records the mapping with `TempNumbers.map` (see [temp-numbers](temp-numbers.md)) and returns the PID as
the result's `entityId`. Times are the change's `eventAt`. A malformed payload is `REJECTED VALIDATION_FAILED`, never a
server error. After commit, `PatientDuplicateUploadCheck` runs the duplicate check.

## Audit

`PATIENT_REGISTERED`, entity `patient`, details `{pid, quick, offline}` only (no names, phones, NIC, address or allergy
text). Offline rows carry the device id.

## Not done

Photo (file upload), a settings screen for the registration rules.

When the server cannot be reached, the registration screen on a set-up computer queues the registration as a `patient.register` change ([sync upload](sync-upload.md)) and shows a temporary number.

## Reading the duplicate review queue

`GET /api/v1/patients/duplicates` and `GET /api/v1/patients/duplicates/{id}` need `duplicate.review`. Each patient shown is written to the audit log as `PATIENT_RECORD_VIEWED` with `view: duplicate-review` (AHMS-30).

## Preview likely duplicates

`POST /api/v1/patients/duplicates/preview` needs `patient.create` and a **full** `patient.view` grant, because the answer names other patients; an absent or limited grant gets 403. Used by the wizard while the front desk types. It reads only: nothing is saved, flagged, merged or audited. It is a POST so that no personal data is put in a URL.

Body, every field optional: `firstName`, `lastName`, `dateOfBirth`, `ageYears`, `mobile`, `nic`.

Answer: the saved patients at or above the duplicate flag threshold (the `limits.duplicate_flag_threshold` setting), highest score first:

```json
[{ "pid": "<pid>", "firstName": "<first>", "lastName": "<last>", "score": 85, "reasons": ["SAME_NAME", "SAME_DOB"] }]
```

With the seeded rules the threshold is reached by a shared date of birth, phone or NIC alone, or a similar name alone.
