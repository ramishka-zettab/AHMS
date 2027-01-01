# Therapy sessions, rooms and therapists API

AHMS-65. Paths are under `/api/v1/treatment`.

## Sessions

| Endpoint | Key | What it does |
|---|---|---|
| `GET /sessions?date=` | `treatment.plan.manage`, full | the day: slot times, buffer, same-sex rule, rooms, therapists, and every session with patient name and number |
| `POST /sessions` `{pid, therapyId, planLineId, roomId, therapistIds, date, time}` | same | 201 with the session, or 400 naming the rule that refuses it |
| `POST /sessions/{id}/cancel` `{reasonCode}` | same | reason from `session_cancel_reason`. 409 when it is not scheduled any more |
| `POST /sessions/{id}/no-show` `{reasonCode}` | same | reason from `session_no_show_reason`. 409 as above |
| `GET /sessions/mine?date=` | `therapy.session.record` | the signed-in therapist's sessions, with allergies and package sessions left. Every patient shown is audited as `PATIENT_RECORD_VIEWED` |

What refuses a booking (`validation.<code>` on the field):

| Field | Code | Rule |
|---|---|---|
| `roomId` | `RoomBusy` | another session, with its buffer, holds the room |
| `therapistIds` | `TherapistBusy` | the same for one of the therapists |
| `time` | `PatientBusy` | the patient has another session; the buffer does not count here |
| `therapistIds` | `SameSex` | a therapist's sex differs from the patient's while `ward.therapy_same_sex` is not `NO` |
| `therapistIds` | `StaffCount` | not exactly as many as the therapy needs |
| `roomId` | `RoomType` | the room is not of the therapy's type |
| `time` | `SlotTime` | not one of `ward.therapy_slot_times`, or the slot times or the buffer are not set |
| `date` | `NotInPast` | before today |
| `pid`, `therapyId`, `planLineId`, `roomId`, `therapistIds` | `Unknown` | not known, or not in use; `planLineId` is a line of the patient's plan as it is now, for the same therapy |

A repeated booking is refused with a busy code, so it never makes a second session.

States: `SCHEDULED` → `IN_PROGRESS`, `SKIPPED`, `CANCELLED`, `NO_SHOW`; `IN_PROGRESS` → `DONE`, `PARTIAL`, `SKIPPED`. The
others are final. Starting and ending a session is AHMS-69.

Audit: `THERAPY_SESSION_BOOKED`, `THERAPY_SESSION_CANCELLED`, `THERAPY_SESSION_NO_SHOW`, with ids and the reason code.

## Rooms and therapists

| Endpoint | Key, full grant | What it does |
|---|---|---|
| `GET`, `POST /rooms`, `PUT /rooms/{id}` `{name, roomType, active, version}` | `settings.edit` | therapy rooms. 409 when the name is taken or the version is old |
| `GET`, `POST /therapists`, `PUT /therapists/{id}` `{userId, genderCode, active, version}` | `user.manage` | who is a therapist. 409 when the account already is one or the version is old |
| `GET /therapists/users` | `user.manage` | accounts that can still be given a profile |

Nothing is deleted; `active: false` keeps it out of new bookings. Bookings already made stay.
