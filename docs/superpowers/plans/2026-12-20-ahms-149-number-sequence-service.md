# AHMS-149 Number sequence service: plan

Task: AHMS-149. Depends on AHMS-144 (settings module, not built). Decisions: Q8, Q11, Q14 are "Standard default", approved to build on only for Q8 (owner, 2026-12-19); Q11 and Q14 use the formats written in the Jira issue.

## Decisions (autonomous run)
- Allocation is one `UPDATE ... RETURNING` in a `REQUIRES_NEW` transaction: row lock, no repeat even when the caller rolls back (gaps allowed).
- Reset rule is applied inside that statement, in the `Asia/Colombo` calendar; a clock going backwards never restarts a period (it could repeat numbers).
- A trigger blocks moving a counter back, deleting a row and changing type or reset rule; a `YEARLY` format must contain `{YYYY}`.
- Seed is insert-only (`ON CONFLICT DO NOTHING`) so admin format edits survive. Only the six types with a decided format are seeded; other modules add theirs.
- Step 4 (settings UI): the API (list, change format, preview, validation) is built; the screen waits for the settings module (AHMS-144), see follow-up.

## Steps (each: step → verify: check)
1. `NumberFormat` parse and render → verify: `NumberFormatTest` (18 cases).
2. Table, trigger, seed → verify: `NumberSequenceIT` seed, DB guard tests.
3. `NumberSequenceService.next` with reset rules → verify: `NumberSequenceIT` never, yearly, daily, clock back, device.
4. Concurrency and rollback → verify: 50 parallel requests give 50 unique numbers; rolled-back caller does not reuse.
5. Admin API → verify: validation, preview, audit, permission tests.
6. Docs, CHANGELOG, full `./mvnw verify`.

## What changed from the plan
- Tests and code were written together, so the red-first step was not observed.
