# M04 · OPD (visits)

- **Jira epic:** AHMS-5 (M04 · OPD)
- **Built so far:** AHMS-84 (schema, visit service, consultation charge)

## Purpose
An appointment is not a visit. Every attended encounter, booked or walk-in, is one visit, and each visit is paying or
non-paying (Q10, standard default, not yet approved by the hospital).

## Screens and API
None yet. Check-in (AHMS-96), walk-in (AHMS-100) and the queue (AHMS-89) call `com.zettab.ahms.opd.VisitService`.
**The service checks no permission**: each endpoint that calls it must (`appointment.manage` for reception).

| Method | What it does |
|---|---|
| `walkIn(patientId, doctorId, type, reason, userId)` | a visit without an appointment; `type` null takes the patient's default |
| `checkIn(appointmentId, type, reason, userId)` | today's `BOOKED` appointment becomes a visit and is marked `ARRIVED` |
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

**Until the price list (AHMS-86) exists, no paying visit can be completed**: there is no price to look up.

## Data
Schema `opd`, migration `V017` ([database](../database.md)). Visit number: `VISIT`
([number sequences](../number-sequences.md)). Invoicing (AHMS-115) moves `COMPLETED` to `BILLED`.
`IN_CONSULTATION` is set by the queue (AHMS-89), which also issues `queue_token` rows.

## Offline mode
Not built. Offline walk-in is part of AHMS-100.
