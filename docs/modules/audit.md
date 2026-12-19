# Audit

- **Jira epic:** AHMS-2 (M01 · Identity, roles & settings); built in AHMS-131
- **Sprint(s):** S1
- **Owner:** M3

## Purpose
Keeps a log of who did what to which record that nobody can change afterwards, and lets the hospital prove the log is
complete. Every other module calls it from inside its own transaction.

## Screens
None yet.

## API group
None. Modules call `com.zettab.ahms.audit.AuditService.record(AuditEvent)` in Java; there is no REST endpoint.

## Entities
`audit.audit_event` (migration `V002__audit_event.sql`): `id`, `at`, `user_id`, `device_id`, `ip_address`, `action`,
`entity`, `entity_id`, `before_hash`, `after_hash`, `details` (json), `prev_hash`, `hash`.
Link to `docs/database.md` once AHMS-47 writes it.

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
- **Read access.** Record a read with a read action such as `PATIENT_RECORD_VIEWED`; it is chained like any other.

## Settings used
`ahms.audit.verify-cron` in `application.yml` (Spring cron, default nightly 02:30; `-` turns the check off). It is a
deployment setting, not an admin setting.

## Offline mode
Not applicable yet. The sync design (AHMS-98) decides how audit rows made offline are merged into one chain.

## Charges emitted
None.

## Permissions
None yet (no endpoint).

## Open decisions
- Wiring of read-access logging into the patient and store screens, and the on/off setting for it, come with the
  patient, store and settings modules.
- The app should connect as a separate non-owner role with only SELECT and INSERT on this table: AHMS-45.
