# Therapy sessions, rooms and therapists API

AHMS-65, AHMS-69. Paths are under `/api/v1/treatment`.

## Sessions

| Endpoint | Key | What it does |
|---|---|---|
| `GET /sessions?date=` | `treatment.plan.manage`, full | the day: slot times, buffer, same-sex rule, rooms, therapists, and every session with patient name and number |
| `POST /sessions` `{pid, therapyId, planLineId, roomId, therapistIds, date, time}` | same | 201 with the session, or 400 naming the rule that refuses it |
| `POST /sessions/{id}/cancel` `{reasonCode}` | same | reason from `session_cancel_reason`. 409 when it is not scheduled any more |
| `POST /sessions/{id}/no-show` `{reasonCode}` | same | reason from `session_no_show_reason`. 409 as above |
| `GET /sessions/mine?date=` | `therapy.session.record` | the signed-in therapist's sessions, with allergies, package sessions left, `usesHeat` and `ruleMissed`. Every patient shown is audited as `PATIENT_RECORD_VIEWED` |
| `POST /sessions/{id}/start` `{systolic, diastolic, preChecks}` | `therapy.session.record` | 204. See [Recording a session](#recording-a-session-ahms-69) |
| `POST /sessions/{id}/end` `{outcome, reasonCode, from}` | same | 204. `DONE`, `PARTIAL` or `SKIPPED` |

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
others are final.

Audit: `THERAPY_SESSION_BOOKED`, `THERAPY_SESSION_CANCELLED`, `THERAPY_SESSION_NO_SHOW`, with ids and the reason code.

## Recording a session (AHMS-69)

Only a therapist of the session records it; for anyone else it is a 404. The same start or end sent again changes nothing.
409 when the session is in another state.

**Start**, on the session's own day (Asia/Colombo). What refuses it:

| Field | Code | Rule |
|---|---|---|
| `session` | `NotToday` | the session is planned for another day |
| `preChecks` | `PreCheckMissing` | not every item in use of `session_pre_check` is ticked |
| `preChecks` | `UnknownCode` | not an item of that list |
| `diastolic` | `BpOrder` | not below the systolic value |
| `systolic` | `BpWindowNotSet` | the therapy uses heat and one of the four `ward.heat_bp_*` settings is not set |
| `systolic` | `BpOutsideWindow` | the therapy uses heat and the blood pressure is outside those settings |

**End**: `PARTIAL` and `SKIPPED` need a reason from `session_skip_reason`. A session that has not started can only be skipped.
`from` is the state the therapist saw, `SCHEDULED` or `IN_PROGRESS`. A start saved on their computer and not yet sent
does not count, because the server may refuse it. A running session is skipped only by the therapist who started it, or
with `from: IN_PROGRESS`; otherwise it is a 409, because the person skipping may not know that another therapist started
it.

**What `DONE` and `PARTIAL` cost**, decided once, in the same transaction:

1. The package of the patient's plan, when it covers that day. The sessions of one day use one package session together.
   No charge is sent.
2. Otherwise one `THERAPY` charge at the price of the session's day, with the key `treatment-session-<id>`. `NoPrice` on
   `priceItemId` when there is no price for that day. Who pays follows the admission of that time, else the visit of that
   day, else the patient's usual type.

Audit: `THERAPY_SESSION_STARTED`, `_DONE`, `_PARTIAL`, `_SKIPPED`, with ids, codes and how it was paid. Blood pressure is
not in the audit.

### Offline upload

Change types `treatment.session-start` and `treatment.session-end`; the payload is the body above plus `sessionId`. The
times are those of the computer. A start that misses a rule when it arrives is **recorded and marked** (`ruleMissed`:
`PRE_CHECK_MISSING`, `BP_WINDOW_NOT_SET`, `BP_OUTSIDE_WINDOW`), because the treatment was already given.
Refused: `NOT_FOUND` (unknown, or not this therapist's), `SESSION_CLOSED` (cancelled or ended meanwhile, or a skip without
`from: IN_PROGRESS` of a session that another therapist started, also one queued behind the computer's own refused start),
`VALIDATION_FAILED`. "My
sessions" shows the therapist their own refused steps on that computer until they dismiss them. The list kept on the computer is [`therapySessions`](sync-pull.md#module-lists).

## Rooms and therapists

| Endpoint | Key, full grant | What it does |
|---|---|---|
| `GET`, `POST /rooms`, `PUT /rooms/{id}` `{name, roomType, active, version}` | `settings.edit` | therapy rooms. 409 when the name is taken or the version is old |
| `GET`, `POST /therapists`, `PUT /therapists/{id}` `{userId, genderCode, active, version}` | `user.manage` | who is a therapist. 409 when the account already is one or the version is old |
| `GET /therapists/users` | `user.manage` | accounts that can still be given a profile |

Nothing is deleted; `active: false` keeps it out of new bookings. Bookings already made stay.
