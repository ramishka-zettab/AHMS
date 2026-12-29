# AHMS-96: appointment calendar

Sources: Jira AHMS-96; [PLAN] sitemap and lifecycles; Q11 (standard default, not yet approved); [V10] `opd.js`
appointments screen. Builds on AHMS-93 (slots), AHMS-89 (check-in), AHMS-84 (schema).

## Decisions
- `appointment.manage` for every endpoint and the screen. No new permission key. Finding a patient also needs `patient.view`.
- The appointment token (`A-nnn`) is issued at check-in, as AHMS-89 built it, not at booking as in [V10].
- Visit type: stored on the appointment only when it differs from the patient's default, with a reason (same rule as
  walk-in). Check-in uses it. New columns `visit_type`, `type_change_reason` (`V039`).
- Booking and rescheduling take only a time the slot calculation offers (no past, leave or taken slot), with the doctor
  row locked so two computers cannot take one slot.
- Reschedule keeps the status `BOOKED`; the audit log records it. Cancel needs an active `appointment_cancel_reason`.
  No-show and check-in: today only. Only a `BOOKED` appointment can be changed.
- Calendar: day view (a column per doctor) and week view (one doctor, Monday to Sunday).
- Online only.

## Out of scope
Reminders and online booking (R2/R3), bulk move on leave (R2), offline use. "Book appointment" on the registration
screen (AHMS-251) is a separate follow-up.

## Steps
1. `V039` and check-in using the booked type → verify: IT.
2. Book, reschedule, cancel, no-show API → verify: IT (401, 403, slot taken, past, leave, states, audit).
3. Calendar API → verify: IT, and SC4 (book, check in, visit and token).
4. Screen `/appointments` → verify: component tests, lint, build.
5. Docs, changelog, three languages → verify: locale tests, browser check.

## What changed from the plan
- The migration is `V039`: `V037` and `V038` were taken on `dev`.
- After review: completing a visit also audits the appointment, the screen locks while a change is saved, and the open
  appointment follows the reloaded calendar.
