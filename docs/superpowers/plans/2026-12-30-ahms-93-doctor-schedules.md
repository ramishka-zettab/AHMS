# AHMS-93: doctor schedules and leave

Sources: Jira AHMS-93; [PLAN] sitemap ("Doctor schedules", Reception) and Q11 (standard default, not approved); [V10] `opd.js`
schedules screen; owner decision 2026-12-30 (below). Where [V10] shows 20-minute slots, the default (10, `limits.token_slot`) wins.

## Decisions
- **Who edits (owner, 2026-12-30):** `user.manage` creates and edits doctor profiles (user, registration number, title, room,
  gender, active). `appointment.manage` sets weekly sessions and leave. No new permission key.
- Schedules and leave are one screen at `/schedules` (`appointment.manage`); doctor profiles are one screen at
  `/admin/doctors` (`user.manage`). Both need the server.
- Week view: the current week (Monday to Sunday, hospital time), today marked, no week navigation; one row per active doctor
  (name, room); a cell shows each session "start–end" with "N booked" (that day's appointments not `CANCELLED`), "On leave",
  or "—". Below: upcoming leave with "N to move" or "No clashes", and rooms today (room, name, title, registration number,
  today's hours or "Closed").
- Sessions: add and remove per doctor and weekday. Active sessions of a doctor must not overlap (409). Removing deactivates;
  adding one with the same start time again reactivates it.
- Leave: doctor, from, to, reason (required). From is not before today; to is not before from. Saving answers with the number
  of clashing bookings: `BOOKED` appointments of that doctor from now on inside the range, today included. No edit or delete.
- Slots: `GET /api/v1/opd/doctors/{id}/slots?date=` returns free start times of `limits.token_slot` minutes inside the active
  sessions of that weekday: none on leave or for an inactive doctor, without times taken by appointments that are not
  `CANCELLED` or `NO_SHOW`, and without past times today. AHMS-96 books from this. An unset slot length is refused, never assumed.
- Every change is audited with ids only. No clinical or patient data on these screens.
- No migration: `opd.doctor_profile`, `opd.schedule` and `opd.leave` exist (`V017`).

## Out of scope
Bulk moving or notifying patients on leave (R2), the appointment calendar (AHMS-96), offline use.

## Steps
1. Doctor profile API → verify: IT (403 without `user.manage`, 401, validation, duplicate user 409, audit).
2. Sessions, leave, week view and slots API → verify: IT (403, overlap, reactivate, clash count, slots with leave and bookings).
3. Admin doctor screen → verify: component tests; menu expectations in `roles.test.ts`.
4. Schedules screen → verify: component tests.
5. Docs (`docs/modules/M04-opd.md`, `CHANGELOG.md`), three languages for every label.
