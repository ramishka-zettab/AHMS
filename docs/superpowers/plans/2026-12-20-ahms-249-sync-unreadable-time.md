# AHMS-249: an unreadable change time no longer stops a device's queue

Jira: [AHMS-249](https://zettabv2.atlassian.net/browse/AHMS-249). Found in the review of PR #67 (AHMS-248).

## Problem

`SyncUpload.Change` declares `eventAt` / `enteredAt` as `java.time.Instant`, so Jackson parses them while reading
the request. A value it cannot read (not ISO-8601, or a year beyond `Instant`'s range of about ±1,000,000,000)
fails the whole request with `400`. Nothing is settled, the device sends the same batch again, gets the same 400,
and its queue is stuck behind that one change.

## Decision (issue step 1)

**Refuse per change.** An unreadable time is `REJECTED` with `INVALID_TIME`, exactly like a readable time outside
the window (AHMS-248), and the changes behind it are still settled. Reasons:

- A refusal is final and moves to the device's conflict queue, which is where a bad change belongs. The
  alternative (a client contract telling a device to drop or repair the change itself) puts a safety rule in
  every client, and a client that gets it wrong stops its whole queue, which is the failure this issue is about.
- It is the same outcome a readable bad time already gets, so the device needs no new handling.

Details:

- The two fields become text (`String`) in `SyncUpload.Change` and are parsed in `SyncUploadService` with
  `Instant.parse` (ISO-8601; an offset such as `+05:30` is accepted, as before).
- A **missing** (`null`) time is still a malformed batch (`400`, `NotNull`), unchanged. Any text that is present
  but cannot be read, including an empty string, is `INVALID_TIME`.
- The check runs first, together with the window check, so no other refusal tries to store an unreadable time.
- `sync.idempotency` stores NULL for an unreadable time (the V015 CHECK already allows NULL only for
  `INVALID_TIME`; no migration needed). The other time is stored if it is readable and inside the window.
- The audit row keeps both times as sent (text), cut to the first 100 characters so an oversized value cannot
  bloat the audit table.
- Contract note: a JSON number (epoch seconds) was accepted before only because Jackson's `Instant` reader allows
  it; the documented contract was always ISO-8601 text. A number is now read as text and refused with
  `INVALID_TIME`. No client exists yet (the client outbox is AHMS-156), so nothing breaks.

## Steps

1. Failing IT in `SyncUploadIT`: change 1 with `eventAt` `-1000000001-01-01T00:00:00Z`, change 2 normal
   → verify: fails today (400); after the fix `REJECTED INVALID_TIME`, then `APPLIED`, `ackedSeq` 2, the
   idempotency row has NULL `event_at` and the sent `entered_at`, and the audit row holds the text as sent.
2. Failing IT: `enteredAt` `"not a time"` → verify: `REJECTED INVALID_TIME`, handler not called, next change applies.
3. Failing IT: a repeat of the same batch answers `replayed: true` with `INVALID_TIME` (settled once).
4. Existing IT `badInputIsRefusedWithTheStandardError` gains a case: a change with no `eventAt` → still 400.
5. Implement: `String` fields, parse in `settle`, `INVALID_TIME` for a parse failure, NULL storage, audit text
   cut to 100 characters, `ChangeContext` still gets `Instant`s → verify: the ITs above and all existing sync,
   patient-register-sync and temp-numbers ITs pass.
6. Docs: `docs/api/sync-upload.md` (time rule, the decision, the number note), `CHANGELOG.md` Fixed entry
   → verify: read.
7. `./mvnw -B verify` in `backend/` → verify: green; note whether integration tests ran or were skipped (no
   Docker on the runner PC; CI runs them).

## What changed from the plan

After review round 1 the `eventAt` and `enteredAt` fields became `JsonNode` instead of `String`, so an object or an
array is also refused per change (`INVALID_TIME`) instead of failing the whole request with `400`. A number, an
object or an array is no longer read as text.
