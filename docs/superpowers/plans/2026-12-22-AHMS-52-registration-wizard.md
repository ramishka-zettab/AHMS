# AHMS-52 Registration wizard (online-only) Implementation Plan

**Goal:** Reception registers a patient in four steps and sees likely duplicates while typing.

**Spec:** Jira AHMS-52. Owner decision 2026-12-22: online-only now; add a duplicate preview call; block Save while
offline; show the not-yet-built success buttons disabled; follow-up issues for offline save and the buttons.

**Constraints:** no new dependency; no business rule copied into the frontend (phone digits, adult age stay on the
server); EN/SI/TA for every label; duplicates are only shown, never merged; endpoint checks `patient.create`.

## Task 1: `POST /api/v1/patients/duplicates/preview`

- Body `{firstName,lastName,dateOfBirth,ageYears,mobile,nic}`, all optional. Returns
  `[{pid,firstName,lastName,score,reasons}]` for pairs at or above `FLAG_THRESHOLD`, highest score first.
- Writes nothing: no flag, no audit row, no PID. POST, so no personal data is in a URL.
- Test: `PatientDuplicatePreviewIT` (match, below threshold, nothing written, 403, bad input).

## Task 2: wizard page `/patients/register`

- `modules/registration/`: `api.ts`, `form.ts` (state, per-step required checks, request body, server field to step),
  `RegistrationPage.vue`. Route and menu entry need `patient.create`.
- Tests: `form.test.ts`, `RegistrationPage.test.ts`, updated `roles.test.ts`, locale key test.

## Task 3: docs

`docs/api/patient-registration.md`, `CHANGELOG.md`.

## Review focus

- Double click on Register: one request.
- A late duplicate answer for old input is dropped.
- Server rejects a field (for example guardian needed): the wizard returns to that step and names the field.
- Going offline on the last step: Save disabled, typed data kept.
- A failed reference list: the user is told and can retry.
