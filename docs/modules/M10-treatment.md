# M10 · Treatment

- **Jira epic:** M10 · Treatment
- **Built so far:** AHMS-48 (tables, therapy catalogue), AHMS-53 (packages and entitlements),
  AHMS-61 (treatment plans), AHMS-65 (session scheduler), AHMS-69 (session record)

## Purpose
The therapies the hospital gives, the packages it sells, each patient's treatment plan and the therapy sessions.

## Screens
**Therapy catalogue** (`/admin/therapies`, admin): name in three languages, minutes, room type, staff needed, price list
item, usual oil and temperature, whether it uses heat, in use or not.

**Package catalogue** (`/admin/packages`, admin): name in three languages, days, sessions, price list item, in use or not.

**Patient packages** (`/packages`, reception, cashier, admin): each package sold, with sessions used and left, the last valid
day and its state; sell a package at a visit of today; cancel an unused one.

**Treatment plans** (`/treatment-plans`, doctor, therapist): find a patient by number, type the plan from the doctor's paper
(therapy, days, how often, time), change it, and see its days against the package.

**Therapy schedule** (`/therapy-schedule`, doctor, therapist): a day by room or by therapist; book a session at a free slot
time, from a plan or on its own; cancel it or mark a no-show, with a reason.

**My sessions** (`/my-sessions`, therapist): the signed-in therapist's own day in order, with allergies and package sessions
left. Here a session is started (checks and blood pressure), ended in full or in part, or skipped. Works offline. A step saved
on the computer that the server then refuses is shown here to the therapist who made it, until they press **I have seen
this**. A skip made without knowing that the session is running is refused.

**Therapy rooms** (`/admin/therapy-rooms`) and **Therapists** (`/admin/therapists`), admin: what sessions are booked on.

## API group
`/api/v1/treatment`: [therapies](../api/therapies.md), [packages](../api/packages.md),
[treatment plans](../api/treatment-plans.md), [sessions, rooms and therapists](../api/therapy-sessions.md).

## Entities
Schema `treatment`, `V056` and `V065` to `V068` ([database](../database.md#treatment)).

## Rules
- A therapy takes 10 to 180 minutes and needs 1 to 4 staff.
- Its price is an item of the price list in the category `THERAPY`; the therapy holds no amount. A charge keeps the
  price of its service date, so a new price reaches new charges only.
- A therapy is never deleted, only taken out of use.
- **One package session is one therapy day** (AHMS-61; project owner, 2027-01-01): the completed or partial sessions of
  one day use one package session together. A session counts once, only for the same patient, and never beyond the
  sessions bought. The database enforces it.
- A package is charged once, when it is sold. Using a session sends no charge.
- It can be used from the day of sale for `limits.package_validity` days, that day included.
- Only a package with no used session can be cancelled, within `limits.package_cancel_window` days of the sale; the whole
  charge is reversed (project owner, 2027-01-01). Refunding part of a used package is AHMS-135.
- A plan is versioned: a change adds a version, and earlier ones are kept as they were. The system records the plan; it
  never proposes one.
- A planned day outside its package's valid days, or after the last free session, is shown as charged separately.
- No room, therapist or patient is booked twice at one time. A room and a therapist are held for the therapy's minutes plus
  the buffer, a patient for the minutes alone. The database refuses an overlap, also for two bookings at the same moment.
- A session keeps the minutes and the buffer it was booked with.
- Every therapist of a session has the patient's recorded sex, unless the admin turned the rule off.
- A session follows C24: scheduled, in progress, then done, partly done or skipped; or cancelled or no-show. All but the
  first two and done need a reason. A session that does not happen frees its time.

- A session starts only on its own day, by one of its therapists, with every pre-check ticked and the blood pressure typed
  (AHMS-69). A therapy that uses heat starts only within the hospital's limits; the screen says to ask the doctor. There is
  no override: measure again, or skip with a reason.
- A completed or partial session uses the package of the patient's plan, or sends one charge when that package does not cover
  it. Never both, and never twice.

## Therapy defaults
None is in code, and none has a starting value: the hospital supplies them (Q26).

| Default | Where the admin sets it |
|---|---|
| Room types | reference list `therapy_room_type` |
| Oils | reference list `therapy_oil`, then one per therapy (optional) |
| Temperature in °C | on the therapy (optional) |
| Slot times | setting `ward.therapy_slot_times`; while it is not set, no session can be booked |

## Settings used
| Setting | Not set means |
|---|---|
| `ward.therapy_slot_times` | no session can be booked |
| `ward.therapy_buffer` (starts at 15, from AHMS-65) | no session can be booked |
| `ward.therapy_same_sex` (starts at YES, the default of Q44) | the rule is on |
| `ward.heat_bp_systolic_min`, `_max`, `ward.heat_bp_diastolic_min`, `_max` (clinical approval) | no therapy that uses heat can start |
| `limits.package_validity` | nothing can be sold |
| `limits.package_cancel_window` | nothing can be cancelled |
| `limits.package_nearly_used` (starts at 2, from AHMS-53) | nothing is called nearly used up |

## Offline mode
The catalogues, the plans and the schedule need a connection, like the price list. So does selling or cancelling a package,
because it sends or reverses a charge.

"My sessions" works offline on a computer that is set up: it shows today and tomorrow as last received, checks the same
rules against the limits kept there, and saves starts and ends for [upload](../api/therapy-sessions.md#offline-upload). A
start that misses a rule by the time it is uploaded is recorded and marked, and the screen says to tell the doctor.

## Charges emitted
| When | Kind | Idempotency key |
|---|---|---|
| A package is sold at a visit or an admission | `PACKAGE` | `treatment-package-<entitlement id>` |
| A session ends in full or in part without a package that covers it | `THERAPY` | `treatment-session-<session id>` |

Cancelling reverses it.

## Permissions
`settings.edit`, full grant, for the catalogues. `package.sell` to sell (full) or only see the list (limited), and
`package.cancel` to cancel. `treatment.plan.manage`, full grant, for plans and booking; `therapy.session.record` for
"my sessions"; `user.manage` for therapists ([defaults](../security/rbac-permissions.md)).

## Open decisions
- When package money counts as revenue (C21, AHMS-195). Built as the plan has it: one charge at the sale.
- No package, price, validity or cancellation period is known yet (Q26).
- `package.cancel` for Admin only is a proposal.
- On which days "twice a week" falls: built as the 1st and 4th day of each 7 days, counted from the line's first day.
- The pre-checks are proposed (patient identified, consent, allergies, contraindications) and wait for clinical sign-off. The
  blood pressure limits have no value until a clinician sets them.
- A partial session is charged in full, and partial and skipped share one reason list: both proposed.
- No therapy, room type, oil or slot time is known yet (Q26: real values needed before go-live).
- A patient recorded as "other" can only be booked with a therapist recorded the same, unless the admin turns the same-sex
  rule off. The hospital must say what it wants here (Q44).
