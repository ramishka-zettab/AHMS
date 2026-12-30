# Audit

- **Jira epic:** AHMS-2 (M01 · Identity, roles & settings); built in AHMS-131
- **Sprint(s):** S1
- **Owner:** M3

## Purpose
Keeps a log of who did what to which record that nobody can change afterwards, and lets the hospital prove the log is
complete. Every other module calls it from inside its own transaction.

## Screens
**Audit log** (`/admin/audit`, AHMS-229; route and menu entry need `audit.view`): a table of when, user, action, record and before/after hash, newest first, 20 per page; filters by user, text and date range (calendar days in Colombo time); chain status banner ("Chain intact" with rows checked, or "Chain broken at row N"); a row opens a detail view with device, address and details; **Export CSV** downloads with the same filters. Code: `frontend/src/modules/audit/`. It shows data only where the viewer API is switched on (see Switch below).

## API group
Modules write with `com.zettab.ahms.audit.AuditService.record(AuditEvent)` in Java. Viewers read through
`/api/v1/audit` (AHMS-38, backend only):
- `GET /events?userId&from&to&q&page&size`: page of entries, newest first. `from` inclusive, `to` exclusive (ISO-8601
  instants); `q` is a case-insensitive "contains" match on action, entity, entity id and user id (`%`, `_`, `\` match
  literally). `from` after `to`, or `userId`/`q` over 100 characters, gives `400 VALIDATION_FAILED`.
- `GET /events/{id}`: one entry (includes device and IP), `404` when unknown.
- `GET /events/export`: same filters, `text/csv` attachment `audit-log.csv`, oldest first.
- `GET /chain-status`: `{ "intact", "rowsChecked", "firstBrokenId" }` from `AuditChainVerifier`.

**Switch.** These endpoints exist only when `ahms.audit.viewer-api.enabled=true`: default `false`, `true` in the
`local` and `test` profiles. Decision (AHMS-229): it stayed `false` in staging and prod until sign-in was in place. Sign-in now exists (AHMS-123), so it can be turned on there: a one-line deployment setting, with no code change (AHMS-45 sets up the environments).

## Entities
`audit.audit_event` (migration `V002__audit_event.sql`): `id`, `at`, `user_id`, `device_id`, `ip_address`, `action`,
`entity`, `entity_id`, `before_hash`, `after_hash`, `details` (json), `prev_hash`, `hash`.
See [database.md](../database.md) for the schema conventions and the other schemas.

## Rules
- **Append-only.** UPDATE, DELETE and TRUNCATE are blocked by triggers (which also stop a superuser) and the table
  owner's UPDATE, DELETE and TRUNCATE rights are revoked.
- **Hash chain.** `hash = SHA-256(prev_hash + canonical(row))`, lowercase hex. The first row's `prev_hash` is 64 zeros.
  The canonical form is length-prefixed, so null and empty differ. `at` is kept to microseconds. `details` is stored
  as JSON with sorted keys.
- **Same transaction.** `record` joins the caller's transaction, so an audit row commits or rolls back with the
  action. A transaction-scoped advisory lock keeps writers in order; ids follow commit order.
- **No personal data in `details`.** Only references (ids, codes), never names, contact data or clinical text, because
  a row can never be removed.
- **Required:** `user_id`, `action`, `entity`; a blank value is rejected with `IllegalArgumentException`.
- **Verification.** `AuditChainVerifier.verify()` streams every row in id order and reports the first broken row.
  `AuditChainVerificationJob` runs it on a schedule and logs an ERROR with only the row id when the chain is broken.
- **Export is audited.** Every CSV export first records `AUDIT_LOG_EXPORTED` (entity `audit_event`) in its own
  committed transaction, so it is logged even if the download breaks. Its details hold references only: `userFilter`,
  `from`, `to` and `textSearch=true`, never the search text. The actor is the signed-in user's id (AHMS-126), with the caller's address in `ip_address`. `device_id` stays empty: sign-in does not carry a device id yet (the browser gets one with the offline store, AHMS-156); the constant `unauthenticated` remains only as an unreachable fallback.
- **CSV safety.** RFC 4180 quoting; a cell starting with `=`, `+`, `-`, `@`, tab or CR gets a `'` prefix against
  spreadsheet formula injection.
- **Read access.** Record a read with a read action such as `PATIENT_RECORD_VIEWED`; it is chained like any other.

## Settings used
`ahms.audit.verify-cron` in `application.yml` (Spring cron, default nightly 02:30; `-` turns the check off) and
`ahms.audit.viewer-api.enabled` (default `false`). Both are deployment settings, not admin settings.

## Offline mode
Not applicable yet. The sync design (AHMS-98) decides how audit rows made offline are merged into one chain.

## Charges emitted
None.

## Permissions
`audit.view` (admin) on every `/api/v1/audit/**` endpoint (AHMS-126); a signed-in user without it gets 403 and an `ACCESS_REFUSED` audit row. The screen route and menu entry need the same key; the server check is the one that counts.

## Doctor's queue views (AHMS-139)
The doctor's own queue shows allergies, so each patient it shows is recorded as `PATIENT_RECORD_VIEWED` (entity
`patient`, details `view=my-queue`). The screen asks every few seconds, so there is one row per user, patient and
hospital day. What has been recorded is held in memory and remembered only after the row commits: after a restart, or
on a second server instance, a row can repeat, but none is missed. The home page's figures
(`/api/v1/opd/my-queue/counts`) carry no patient data and are not recorded.

## Open decisions
- Read-access logging: patient profile views (AHMS-267), clinical history views (AHMS-112) and doctor's queue views (AHMS-139) are always recorded;
  there is no on/off setting. Whether one is wanted is open. The store screens get read logging with their modules.
- The app should connect as a separate non-owner role with only SELECT and INSERT on this table: AHMS-45.
