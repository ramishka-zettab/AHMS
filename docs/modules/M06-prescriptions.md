# M06 · Prescriptions

- **Jira epic:** not recorded here
- **Built so far:** AHMS-116 backend (entry, check, dispense queue, entered in error, offline upload)

## Purpose
The doctor writes on a paper pad. The pharmacist types it as written and checks it against the paper, so that it can be
dispensed (AHMS-121). The system records; it never suggests a medicine or a dose.

## Screens
Not built yet: the entry screen is the second part of AHMS-116.

## API group
`/api/v1/prescriptions`, see [prescriptions](../api/prescriptions.md).

## Entities
`clinical.prescription` and `clinical.prescription_line` (`V051`), see [database](../database.md). Number type `RX`.

## Rules
- A prescription is saved already checked; an unchecked one cannot exist.
- Lines are written with their prescription and never changed, added or removed.
- A saved prescription is never edited or deleted. The one change is `CHECKED` to `ENTERED_IN_ERROR` with a reason,
  which frees its paper number.
- One paper number, one prescription.
- A patient is found from today's visits or by the exact PID; there is no name search
  ([data scope](../security/data-scope.md)).

## Settings used
Reference lists `medicine_frequency` and `medicine_when` (proposed values), number format `RX`.

## Offline mode
Entry works offline and uploads later (`pharmacy.prescription`). The dispense queue and entered in error need the
server.

## Charges emitted
None. Dispensing charges (AHMS-121).

## Permissions
`prescription.enter` and `prescription.verify` to save, `pharmacy.dispense` for the queue and a prescription,
`prescription.verify` for entered in error. All need a full grant.

## Open decisions
Q13 (typing and checking), Q14 (paper pads) and C6: standard defaults, not yet approved by the hospital.
