# AHMS-131: Audit module (append-only, hash chain) — plan

Jira: https://zettabv2.atlassian.net/browse/AHMS-131 · Depends on AHMS-77 (backend skeleton, Done).

## Goal

An `audit.audit_event` table that cannot be changed after insert, an `AuditService.record(...)` any module can
call inside its own transaction, a SHA-256 hash chain over the rows, and a verification job that proves the chain.

## Decisions and assumptions (autonomous run, no human asked)

1. **Append-only is enforced twice.** (a) Privileges: `REVOKE UPDATE, DELETE, TRUNCATE ... FROM PUBLIC, CURRENT_USER`
   so the app role (today the same role that runs Flyway and owns the table) keeps only `SELECT` and `INSERT`.
   (b) Triggers that raise an error on `UPDATE`, `DELETE` and `TRUNCATE`, because PostgreSQL superusers (the local
   Docker and Testcontainers users) ignore privileges. A separate, non-owner app role is an ops task for the
   environments issue (AHMS-45), not this one.
2. **Column `user`** is a reserved word, so the column is `user_id` (text reference; no users table exists yet).
   `ip_address` and `device_id` are text, passed in by the caller (no auth module yet).
3. **Hash** = SHA-256 hex of `prev_hash` + a canonical, length-prefixed encoding of the row
   (`at`, `user_id`, `device_id`, `ip_address`, `action`, `entity`, `entity_id`, `before_hash`, `after_hash`, `details`).
   `at` is truncated to microseconds (PostgreSQL precision) before hashing. The first row's `prev_hash` is 64 zeros.
4. **`details`** is a `Map<String, String>` written as JSON with keys sorted, stored in a `json` column (kept
   verbatim, unlike `jsonb`), so the verifier hashes exactly the stored text. Values are references (ids, codes),
   never names or other personal data; this is a Javadoc and review-checklist rule (issue step 4 says "review
   checklist item").
5. **Chain order under concurrency**: `record` takes a transaction-scoped advisory lock (`pg_advisory_xact_lock`),
   reads the last hash, inserts. The lock is held until the caller's transaction ends, so ids follow commit order.
   `record` joins the caller's transaction (`REQUIRED`), so an audit row commits or rolls back with the action.
6. **Verification job**: `AuditChainVerifier.verify()` walks all rows by id and reports the first broken row;
   `AuditChainVerificationJob` runs it on a cron from config `ahms.audit.verify-cron` (default nightly) and logs an
   ERROR with the row id only when the chain is broken.
7. **Read-access logging (issue step 3)**: the patient and store modules do not exist yet, and "as configured" needs
   the settings module. This change gives them the call (`record` with a read action, e.g. `PATIENT_RECORD_VIEWED`)
   and tests that a read event is chained like any other. Wiring the real screens and the on/off setting happens in
   those modules. Stated as a Gap in the PR.

## Steps

1. Migration `V002__audit_event.sql`: table, checks (hash format), unique `hash`, triggers, revokes
   → verify: `AuditEventTableIT` shows UPDATE/DELETE/TRUNCATE fail and the owner's grants are only SELECT/INSERT.
2. `AuditHasher` (canonical form + SHA-256) → verify: `AuditHasherTest` (deterministic; null vs empty differ;
   every field changes the hash; details key order does not matter).
3. `AuditService.record(AuditEvent)` → verify: `AuditServiceIT` (row chained to previous; read-access event
   recorded; blank action rejected; 20 concurrent records leave an intact chain).
4. `AuditChainVerifier` + `AuditChainVerificationJob` → verify: `AuditChainVerifierIT` (intact chain passes; a
   forged row and an edited row are detected, both inside a rolled-back transaction so the shared test DB stays clean).
5. Docs: `docs/modules/audit.md`, `CHANGELOG.md` → verify: files present and accurate.
6. `./mvnw -B verify` green → verify: output read.
