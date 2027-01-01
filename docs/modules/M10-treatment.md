# M10 · Treatment

- **Jira epic:** M10 · Treatment
- **Built so far:** AHMS-48 (tables, therapy catalogue)

## Purpose
The therapies the hospital gives, the packages it sells, each patient's treatment plan and the therapy sessions.

## Screens
**Therapy catalogue** (`/admin/therapies`, admin): name in three languages, minutes, room type, staff needed, price list
item, usual oil and temperature, in use or not.

## API group
`/api/v1/treatment`: [therapies](../api/therapies.md).

## Entities
Schema `treatment`, `V056` ([database](../database.md#treatment)). Only `therapy` has a service and a screen; the other
tables are filled by AHMS-53 (packages), AHMS-61 (plans), AHMS-65 (rooms, therapists, sessions) and AHMS-69 (session
record).

## Rules
- A therapy takes 10 to 180 minutes and needs 1 to 4 staff.
- Its price is an item of the price list in the category `THERAPY`; the therapy holds no amount. A charge keeps the
  price of its service date, so a new price reaches new charges only.
- A therapy is never deleted, only taken out of use.
- A package session is used once, only by a completed or partial session of the same patient, and never beyond the
  sessions bought. The database enforces it.

## Therapy defaults
None is in code, and none has a starting value: the hospital supplies them (Q26).

| Default | Where the admin sets it |
|---|---|
| Room types | reference list `therapy_room_type` |
| Oils | reference list `therapy_oil`, then one per therapy (optional) |
| Temperature in °C | on the therapy (optional) |
| Slot times | setting `ward.therapy_slot_times`; nothing reads it until the scheduler (AHMS-65) |

## Settings used
`ward.therapy_slot_times` (see above).

## Offline mode
The catalogue needs a connection, like the price list.

## Charges emitted
None yet. Package sales (AHMS-53) and sessions outside a package (AHMS-69) will send theirs.

## Permissions
`settings.edit`, full grant, for the catalogue.

## Open decisions
- No therapy, room type, oil or slot time is known yet (Q26: real values needed before go-live).
- No screen maintains therapy rooms and therapist profiles; AHMS-65 needs both.
