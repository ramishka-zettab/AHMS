# AHMS-73 Inpatient schema with the bed allocation constraint

Sources: Jira AHMS-73; system plan (IPD bed rule, two kinds of inpatient); Q27 (answered), Q28 (standard default).

## Choices

- Schema and tests only, no Java service or endpoint (those are AHMS-74, 79, 82, 91, 127).
- `bigint` keys as built (AHMS-242 is open).
- A bed or an admission never has two overlapping allocations (exclusion constraints, `btree_gist` in `ipd`). The
  insert trigger locks the bed row, so a parallel second insert gets the constraint error and not a deadlock.
- An allocation starts open-ended and can only be closed, by discharge or by a recorded `bed_move` in the same
  transaction (deferred triggers).
- A bed is offered only to an admission of the ward's kind. A paying room has one active bed. A ward's code and kind,
  a room's ward and a bed's room never change.
- Admission status: `ADMITTED`, `DISCHARGED`. The plan defines no list; cancelling is open (AHMS-202). Leaving against
  advice, referral and death are exit types of a discharge (AHMS-127).
- No admission number format is seeded (undecided); `admission_no` is filled by AHMS-82.
- No foreign key for the package and the advance (their tables do not exist), and none from `core.user_ward` (that
  changes a `core` table and the ward assignment rules: AHMS-74).

## Steps

1. `IpdSchemaIT`, one test per rule → verify: fails because the tables do not exist.
2. `BedAllocationConcurrencyIT` → verify: exactly one of two parallel admissions gets the bed, repeatedly.
3. `V048__ipd_admission_and_beds.sql` → verify: both pass.
4. `docs/database.md`, `CHANGELOG.md`; `./mvnw verify`; review rounds; PR into `dev`.
