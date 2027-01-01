# M04 · OPD (visits)

- **Jira epic:** AHMS-5 (M04 · OPD)
- **Built so far:** AHMS-84 (schema, visit service, consultation charge), AHMS-89 (queue), AHMS-93 (doctor profiles, schedules and leave), AHMS-96 (appointment calendar), AHMS-100 (walk-in check-in and today's visits, online; upload of offline walk-ins), AHMS-139 (the doctor's own queue)

## Purpose
An appointment is not a visit. Every attended encounter, booked or walk-in, is one visit, and each visit is paying or
non-paying (Q10, standard default, not yet approved by the hospital).

## Screens and API
Doctors, schedules and leave, queue, walk-in check-in, today's visits and the appointment calendar.

### Doctor profiles, schedules and leave (AHMS-93)
Screens `/admin/doctors` (`user.manage`) and `/schedules` (`appointment.manage`). Both need the server.

| Endpoint (under `/api/v1/opd`) | Needs | What it does |
|---|---|---|
| `GET /doctor-profiles` | `user.manage` | every profile with the account's name |
| `GET /doctor-profiles/users` | `user.manage` | accounts that are not disabled and have no profile |
| `POST /doctor-profiles` | `user.manage` | body `{userId, registrationNumber, title?, room?, genderCode?, active}`; 409 if the user has a profile |
| `PUT /doctor-profiles/{id}` | `user.manage` | the same body without `userId`, plus the `version` read; the account cannot change; 409 if it changed since |
| `GET /schedules/week` | `appointment.manage` | this week's sessions, leave and bookings per active doctor, and upcoming leave |
| `POST /doctors/{id}/sessions` | `appointment.manage` | body `{weekday, start, end}` (1 = Monday); 409 if it overlaps an active session |
| `DELETE /sessions/{id}` | `appointment.manage` | makes the session inactive |
| `POST /doctors/{id}/leave` | `appointment.manage` | body `{from, to, reason}`; answers `toMove` |
| `DELETE /leave/{id}` | `appointment.manage` | cancels leave that has not ended (AHMS-277); the row is kept and no longer counts anywhere; 204 also when already cancelled |
| `GET /doctors/{id}/slots?date=` | `appointment.manage` | free start times, for booking (AHMS-96) |

- **Week:** Monday to Sunday of the current week in hospital time; there is no week navigation. "Booked" counts that
  day's appointments that are not cancelled.
- **Sessions:** removing one makes it inactive; adding the same weekday and start time again brings it back.
- **Leave:** cannot start before today; leave that has not ended can be cancelled, keeping the row. There is no edit or restore. "To move" counts `BOOKED` appointments from now on
  inside the leave. Moving them is not built.
- **Slots:** `limits.token_slot` minutes long, inside that weekday's active sessions. None on leave, for an inactive
  doctor or in the past. An appointment that starts inside a slot, unless cancelled or a no-show, takes it. An unset
  slot length is refused (400).
- **Audit:** every change, with ids only; never the leave reason.

### Appointment calendar (AHMS-96)
Screen `/appointments`, needs the server. Every endpoint needs `appointment.manage`. The screen offers booking only
with `patient.view`, which patient search needs; `POST` itself takes a patient id, as walk-in does.

| Endpoint (under `/api/v1/opd/appointments`) | What it does |
|---|---|
| `GET /calendar?date=&view=DAY\|WEEK&doctorId=` | a column per doctor for the day, or one doctor's Monday to Sunday (`doctorId` required): hours, leave, free slots and appointments |
| `POST /` | body `{patientId, doctorId, date, time, visitType?, typeReason?, reason?}`; 400 unless the time is a free slot |
| `PUT /{id}/time` | reschedule: body `{doctorId, date, time}`, a free slot |
| `POST /{id}/cancel` | body `{reasonCode}`, an active item of the `appointment_cancel_reason` list |
| `POST /{id}/no-show` | today's appointment only |

- **Lifecycle:** `BOOKED` to `ARRIVED` (check-in, `POST /queue/appointments/{id}/check-in`) to `COMPLETED` (visit
  completed); or `CANCELLED` or `NO_SHOW`. Only a `BOOKED` appointment can change (409). A reschedule stays `BOOKED`.
- **Visit type:** stored only when it differs from the patient's usual type, with a reason; check-in uses it.
- **Token:** the `A` token is issued at check-in, not at booking.
- **Audit:** booked, rescheduled, cancelled (with the reason code), no-show, arrived and completed, with ids only.
- **Not built:** reminders, online booking, moving appointments in bulk when leave is added.

### Walk-in check-in and today's visits (AHMS-100)
Screens `/walk-in` and `/visits`. Every endpoint needs `appointment.manage`; finding a patient on the walk-in screen
also needs `patient.view`, and quick registration `patient.create`.

| Endpoint (under `/api/v1/opd`) | What it does |
|---|---|
| `GET /doctors` | active doctors with today's session hours, `onDuty`, waiting count and estimated wait |
| `POST /walk-ins` | body `{patientId, doctorId, visitType?, reason?, complaint?}`; creates the visit and its `W` token; 400 if the doctor is not on duty, 409 on a second open visit |
| `GET /visits/today` | today's visits with four figures: visits, paying, non-paying, not yet billed |

- **On duty:** an active weekly session today and no leave covering today. The time of day is not checked. Without a doctor
  profile and a session (AHMS-93), nobody can be chosen.
- **Estimated wait:** patients waiting ahead times `limits.token_slot`. The plan gives no formula.
- **Billing state:** non-paying is "no charge"; paying is open, to bill (completed) or billed. "Not yet billed" counts
  the visits to bill.
- **Offline:** check-in works, see [Offline mode](#offline-mode); Today's visits needs the server.

### Queue (AHMS-89)
One queue per doctor, restarting each day. Every endpoint needs `appointment.manage`.

| Endpoint (under `/api/v1/opd/queue`) | What it does |
|---|---|
| `GET /` | rooms with the current and waiting patients, and today's bookings that have not arrived |
| `GET /display` | the waiting-room screen: current token and next three per room, no patient data |
| `POST /doctors/{id}/call-next` | body `{currentTokenId}`; marks that token seen and calls the next; 409 if the queue has moved |
| `POST /appointments/{id}/check-in` | today's booking becomes a visit with an `A` token |
| `GET /tokens/{id}` | a token slip, for printing again |

- **Order:** a booked patient whose time has come goes first, earliest slot first; everyone else in arrival order.
  A patient arriving `limits.late_arrival` minutes or more after the slot loses the priority. Paying and non-paying
  are treated alike. (Q11 default, not yet confirmed by the hospital.)
- **Call next** marks the previous token seen and the called visit `IN_CONSULTATION`. It does not complete the visit,
  so nothing is charged.
- **Walk-ins:** `QueueService.walkIn` creates the visit and its `W` token; its screen is AHMS-100.
- **Waiting-room screen** (`/queue/display`): signed in like any page. Opening it locks the session, so it keeps
  refreshing but leaving it asks for the password. Because it keeps refreshing, its session does not time out when idle, but it ends after
  `security.session_max_length` like any other; when the server refuses the session (that, sign-out, disabled user), the screen goes to sign-in. Use an account with only `appointment.manage` on the TV.
- **Locked queue board:** it stops refreshing until it is unlocked, and a token slip that was open is hidden.
- **Offline:** the queue needs the server.

### Doctor's own queue (AHMS-139)
Screen `/my-queue` (`queue.serve`), needs the server. The API also needs a full `patient.view` grant.

| Endpoint (under `/api/v1/opd/my-queue`) | What it does |
|---|---|
| `GET /` | the signed-in doctor's day: `current`, `waiting` (calling order), `toArrive` (booked today, not checked in) and `seen`; each row with patient, age, sex, time, paying or not and active allergies. `doctorId` is null for an account with no doctor profile. Audited once per patient and day ([audit](audit.md)) |
| `GET /counts` | `doctorId`, `total`, `waiting` and `seen` for the home page: no patient data, not audited |
| `POST /call-next` | body `{currentTokenId}`; marks that token seen and calls the next, by the same rules and audit rows as the queue board; 409 if the queue has moved, 404 without a doctor profile |

- **Whose queue:** always the signed-in user's profile; no doctor id is read from the request. An inactive profile still shows its own patients, so that they can be finished.
- **Not built:** prescriptions, admissions and typing by the doctor (R2). The visit is not completed here.

### Visit service
`com.zettab.ahms.opd.VisitService`.
**The service checks no permission**: each endpoint that calls it must (`appointment.manage` for reception).

| Method | What it does |
|---|---|
| `walkIn(patientId, doctorId, type, reason, userId)` | a visit without an appointment; `type` null takes the patient's default |
| `checkIn(appointmentId, type, reason, userId)` | today's `BOOKED` appointment becomes a visit and is marked `ARRIVED`; a null `type` takes the one chosen at booking, if any |
| `changeType(visitId, type, reason, userId)` | paying or non-paying, only while the visit is not finished |
| `complete(visitId, userId)` | finishes the visit and its appointment; completing again changes nothing |

A type that differs from the patient's default, and any later change, needs a reason. The audit log records the
types, not the reason; the visit keeps the latest reason only.

Refusals: an unknown or inactive patient or doctor, or a missing reason, is `InvalidInputException` (400); a second
open visit the same day, or a wrong appointment or visit state, is `VisitConflictException` (409).

## Consultation charge
Completing a paying visit sends one `CONSULTATION` charge ([M12](M12-billing.md)), with source `opd`, the visit id and
the key `opd-visit-<id>-consultation`.

- **Follow-up:** the patient has an earlier completed visit, with any doctor, no more than
  `limits.follow_up_window` days before this one. It is priced with `money.consultation_follow_up_price_item`,
  otherwise with `money.consultation_price_item`.
- **Unset settings:** the completion is refused and the visit stays open. The window is only needed for a patient who
  has an earlier visit.
- **Non-paying:** no charge is sent; the visit records `0.00`.

**A paying visit can be completed only when its price item has a price** on the visit date
([price list](../api/price-list.md), AHMS-86).

## Data
Schema `opd`, migration `V017` ([database](../database.md)). Visit number: `VISIT`
([number sequences](../number-sequences.md)). Invoicing (AHMS-115) moves `COMPLETED` to `BILLED`.
`IN_CONSULTATION` is set by the queue (AHMS-89). `queue_token` holds each token's doctor, status (`WAITING`, `CALLED`, `SEEN`) and times (`V019`); one token per doctor can be `CALLED`.

## Offline mode
On a computer that is set up for offline work, the walk-in screen saves without a connection, also when the network is
up but the server does not answer (a server error is shown, not queued). It searches the patients
kept on the computer and those registered there and not yet uploaded, lists doctors from the pulled `opdDoctors` list,
and gives the token itself. A second walk-in for a patient whose first is still waiting to upload is refused. That check covers only the signed-in
user's own waiting entries (another user's are encrypted, and ones handed over for approval after a forgotten password
cannot be read, AHMS-273); the server refuses the rest at upload. Quick
registration saves there too, under a temporary number, after checking the required fields and the pulled
`registrationRules` (phone digits, adult age); the server flags likely duplicates on upload. The queue board and
Today's visits need a connection. The walk-in uploads as change type
`opd.walk-in` (needs `appointment.manage`).

Payload `{ "pid", "doctorId", "tokenNo", "visitType"?, "reason"?, "complaint"? }`. A temporary patient number in `pid`
is swapped for the permanent one first.

- **Token:** `W-<computer>-<nnn>`, for example `W-REC1-001`, numbered by the computer, restarting daily and kept after
  upload so the printed slip stays valid (owner decision, 2026-12-30). The format is fixed, like temporary numbers; it
  does not follow the `WALKIN_TOKEN` number format.
- **Time:** the visit date, token date and arrival are those of the event, not of the upload.
- **Doctor:** only an inactive doctor is refused; sessions and leave are not checked again, since the patient already
  holds the token.
- **Refused for good:** `UNKNOWN_PATIENT`, `OPEN_VISIT_EXISTS`, `TOKEN_ALREADY_USED`, `VALIDATION_FAILED`.
- A walk-in uploaded on a later day is not on that day's queue board; its visit stays open.
