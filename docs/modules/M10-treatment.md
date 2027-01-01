# M10 · Treatment

- **Jira epic:** M10 · Treatment
- **Built so far:** AHMS-48 (tables, therapy catalogue), AHMS-53 (packages and entitlements)

## Purpose
The therapies the hospital gives, the packages it sells, each patient's treatment plan and the therapy sessions.

## Screens
**Therapy catalogue** (`/admin/therapies`, admin): name in three languages, minutes, room type, staff needed, price list
item, usual oil and temperature, in use or not.

**Package catalogue** (`/admin/packages`, admin): name in three languages, days, sessions, price list item, in use or not.

**Patient packages** (`/packages`, reception, cashier, admin): each package sold, with sessions used and left, the last valid
day and its state; sell a package at a visit of today; cancel an unused one.

## API group
`/api/v1/treatment`: [therapies](../api/therapies.md), [packages](../api/packages.md).

## Entities
Schema `treatment`, `V056` and `V057` ([database](../database.md#treatment)). `therapy`, `package_def` and
`package_entitlement` have a service and a screen; the other tables are filled by AHMS-61 (plans), AHMS-65 (rooms,
therapists, sessions) and AHMS-69 (session record, which calls `EntitlementService.useSession`).

## Rules
- A therapy takes 10 to 180 minutes and needs 1 to 4 staff.
- Its price is an item of the price list in the category `THERAPY`; the therapy holds no amount. A charge keeps the
  price of its service date, so a new price reaches new charges only.
- A therapy is never deleted, only taken out of use.
- A package session is used once, only by a completed or partial session of the same patient, and never beyond the
  sessions bought. The database enforces it.
- A package is charged once, when it is sold. Using a session sends no charge.
- It can be used from the day of sale for `limits.package_validity` days, that day included.
- Only a package with no used session can be cancelled, within `limits.package_cancel_window` days of the sale; the whole
  charge is reversed (project owner, 2027-01-01). Refunding part of a used package is AHMS-135.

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

| Setting | Not set means |
|---|---|
| `limits.package_validity` | nothing can be sold |
| `limits.package_cancel_window` | nothing can be cancelled |
| `limits.package_nearly_used` (starts at 2, from AHMS-53) | nothing is called nearly used up |

## Offline mode
The catalogues need a connection, like the price list. So does selling or cancelling a package, because it sends or
reverses a charge.

## Charges emitted
| When | Kind | Idempotency key |
|---|---|---|
| A package is sold at a visit or an admission | `PACKAGE` | `treatment-package-<entitlement id>` |

Cancelling reverses it. Sessions outside a package (AHMS-69) will send theirs.

## Permissions
`settings.edit`, full grant, for the catalogues. `package.sell` to sell (full) or only see the list (limited), and
`package.cancel` to cancel ([defaults](../security/rbac-permissions.md)).

## Open decisions
- When package money counts as revenue (C21, AHMS-195). Built as the plan has it: one charge at the sale.
- No package, price, validity or cancellation period is known yet (Q26).
- `package.cancel` for Admin only is a proposal.
- No therapy, room type, oil or slot time is known yet (Q26: real values needed before go-live).
- No screen maintains therapy rooms and therapist profiles; AHMS-65 needs both.
