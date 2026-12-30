# AHMS-139: doctor's OPD queue and view-only history

Sources: Jira AHMS-139; [PLAN] OPD flow, doctor screen, SC5; Q17 (answered: the doctor only views); [V10] doctor queue and
history; owner decision 2026-12-30 (below). [V10]'s typing tabs contradict Q17 and are left out.

## Decisions
- **New permission `queue.serve`** (owner, 2026-12-30): call the next patient in one's own queue. Default role: Doctor,
  including an existing Doctor role (versioned migration, as `V016`). Reception's `appointment.manage` is unchanged.
- **My queue** (`/my-queue`, `queue.serve`; the API also needs a full `patient.view` grant): the signed-in user's doctor
  profile only, never a doctor id from the request. Sections: with you now, waiting (queue order), still to arrive (booked
  today, not checked in), seen today. Each row: token, patient name and PID, age, sex, time, paying or not, allergy chips
  or "none known" or "not recorded". One button, "Mark seen, call next" (the plan's words), using the existing queue rules;
  audited. A user with no doctor profile is told so. It replaces the "Consultations" placeholder menu entry.
- **History** (`/patients/{id}/history`, `consultation.view`; API as AHMS-112): timeline, newest first, filter by type,
  allergies shown at the top, paging. Opened from a queue row and from the patient profile. No entry field of any kind.
- **Print history:** browser print of the whole filtered timeline, in the language chosen on screen (en, si, ta); names and
  clinical text as typed, never translated.
- **Home:** for `queue.serve`, "My OPD today" (with seen count) and "Waiting for me".
- Needs the server (offline use is not built for these screens).

## Out of scope
Prescriptions, dispensing and "paper Rx at the pharmacy" (AHMS-116 and the pharmacy counter are not built), admissions,
progress notes, typing by the doctor (R2, AHMS-76).

## Steps
1. Permission, migration, docs → verify: IT (existing Doctor role gets it; admin's removal is not undone by the role script).
2. My-queue API → verify: IT (401, 403, only own queue, no profile, call next, allergies, audit).
3. My-queue screen and home figures → verify: component tests.
4. History screen and print → verify: component tests.
5. Docs, CHANGELOG, browser check.
