# AHMS-248: sync upload refuses far-past times

Jira: [AHMS-248](https://zettabv2.atlassian.net/browse/AHMS-248). Found in the review of PR #66 (AHMS-49).

## Problem

`SyncUploadService` refuses an `eventAt` / `enteredAt` too far ahead (`INVALID_TIME`) but has no lower bound.
Two failures follow from a far-past (or extreme) time:

1. A handler that stores the time (for example `patient.register`) fails on insert, which is an unchecked
   database error: the change becomes `SERVER_ERROR` and the device's queue stops.
2. Even a refusal stops the queue: `record()` writes `event_at` / `entered_at` into `sync.idempotency`
   (`timestamptz NOT NULL`). PostgreSQL stores 4713 BC to 294276 AD only, while an `Instant` can hold year
   ±1,000,000,000. So a time outside that range makes the INVALID_TIME refusal itself fail with a database error.
   The same holds today for a future time beyond 294276 AD.

## Decisions

- **Lower bound:** a config property `ahms.sync.earliest-time` (an `Instant`), default `2000-01-01T00:00:00Z`,
  next to `future-tolerance` in `application.yml`. Reason (in the yml comment): no change can predate the
  system; a computer with a reset clock (1970, 2000) sends nonsense times; and it keeps every accepted time
  inside what PostgreSQL stores. It is a technical floor, not the offline window: how long a computer may stay
  offline is Q3 (AHMS-161), which may later tighten this. A time *before* the floor is refused; the floor itself
  is accepted.
- **Storing a refused time:** for a change refused with `INVALID_TIME`, `sync.idempotency` stores NULL for a
  time that is outside the accepted window (before `earliest-time` or after now + `future-tolerance`); an
  in-window time is still stored. Migration `V015__sync_idempotency_invalid_time.sql` drops NOT NULL on
  `event_at` and `entered_at` and adds a CHECK: both are NOT NULL unless `result_code = 'INVALID_TIME'`.
  The audit row still carries the times as sent (text), so nothing is lost.
  `V015`, not `V014`: open PR #66 (AHMS-49) already uses `V014`.

## Steps

1. Failing IT `aTimeFarInThePastIsRefusedAndTheNextChangeStillApplies` in `SyncUploadIT`: change 1 with
   `eventAt` `-5000-01-01T00:00:00Z` (before PostgreSQL's minimum), change 2 normal → verify: fails today
   (`ERROR`, `NOT_PROCESSED`); after the fix `REJECTED INVALID_TIME`, then `APPLIED`, `ackedSeq` 2, the
   idempotency row has NULL `event_at` and the sent `entered_at`.
2. Failing IT for `enteredAt` `1999-12-31T23:59:59Z` (storable but before the floor) → verify: `REJECTED
   INVALID_TIME`, handler not called; and a change at exactly `2000-01-01T00:00:00Z` is `APPLIED`.
3. Failing IT for a future time beyond PostgreSQL's maximum (`+300000-01-01T00:00:00Z`) → verify: `REJECTED
   INVALID_TIME` and the next change applies.
4. Migration IT (or assertion in the same IT class): inserting an `APPLIED` row with NULL `event_at` into
   `sync.idempotency` is refused by the CHECK → verify: `DataIntegrityViolationException`.
5. Implement: property + constructor parameter, `outsideWindow(Instant)` check replacing `tooFarAhead`, NULL
   for out-of-window times in `record()` when the code is `INVALID_TIME`, migration V015 → verify: the ITs
   above pass, the existing `aTimeFarInTheFutureIsRefused` still passes.
6. Any unit test that constructs `SyncUploadService` directly gets the new parameter → verify: compile.
7. Docs: `docs/api/sync-upload.md` (time window rule, NULL rule), `docs/database.md` sync section mentions V015,
   `CHANGELOG.md` Fixed entry → verify: read.
8. `./mvnw -B verify` in `backend/` → verify: all green, and note whether integration tests ran or were
   skipped (no Docker here).

## What changed from the plan

- The time window is now checked before the unknown-type and permission refusals, not after them. Otherwise an
  `UNKNOWN_TYPE` or `FORBIDDEN` refusal carrying an unstorable time would still fail its idempotency insert and
  stop the queue. IT `anUnknownTypeWithATimeBeyondWhatPostgresqlStoresIsRefusedAndTheNextChangeStillApplies`.
- Integration tests ran in CI only (no Docker on the runner PC); unit tests ran locally.
