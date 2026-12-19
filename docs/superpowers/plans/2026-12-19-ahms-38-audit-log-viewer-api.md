# AHMS-38: Audit log viewer and export (backend part)

**Jira:** https://zettabv2.atlassian.net/browse/AHMS-38
**Decision (user, needs-human 2026-12-19):** option (a). Build the backend part now: a search/filter API, a CSV
export that writes an audit row, and a chain-status endpoint. Do **not** build the UI or the `audit.view` permission
check; both go to a follow-up Jira issue blocked by AHMS-83 (frontend), AHMS-123 and AHMS-126 (login, permissions).

## Goal
An admin client can search the audit log, export it to CSV (every export leaves an audit row), and see whether the
hash chain is intact or where it is broken.

## Design
Package `com.zettab.ahms.audit`, plain `JdbcTemplate` with parameterized SQL, like `AuditService`.

- `AuditLogFilter(String userId, Instant from, Instant to, String q)`: all optional. `from` inclusive, `to`
  exclusive. `q` is a case-insensitive "contains" match on `action`, `entity`, `entity_id` and `user_id`; `%`, `_`
  and `\` in `q` are escaped so they match literally. `from` after `to` → `400 VALIDATION_FAILED` (field `to`).
  `q` and `userId` longer than 100 characters (the column size) → 400.
- `AuditLogEntry`: `id, at, userId, deviceId, ipAddress, action, entity, entityId, beforeHash, afterHash, details`
  (details as the stored JSON text). List and detail use the same shape (device and IP are in it for the detail view).
- `AuditLogQueryService`:
  - `search(filter, PageQuery)` → `PageResult<AuditLogEntry>`, newest first (`ORDER BY id DESC`).
  - `exportCsv(filter, actor, Writer)`: first records `AUDIT_LOG_EXPORTED` (entity `audit_event`) through
    `AuditService.record` in its own committed transaction, so the export is logged even if the download breaks;
    then streams the matching rows, oldest first, as CSV (RFC 4180 quoting; a cell starting with `=`, `+`, `-`, `@`,
    tab or CR is prefixed with `'` against spreadsheet formula injection). Details of the export row are references
    only: `userFilter`, `from`, `to`, and `textSearch=true` when `q` was given (never the `q` text itself, which could
    contain a name).
- `AuditLogController` under `/api/v1/audit`:
  - `GET /events?userId&from&to&q&page&size` → page of entries.
  - `GET /events/{id}` → one entry, 404 when unknown.
  - `GET /events/export` → `text/csv`, `Content-Disposition: attachment; filename="audit-log.csv"`.
  - `GET /chain-status` → `{ "intact": true, "rowsChecked": 12, "firstBrokenId": null }`.
- **Who exported:** there is no login yet, so the actor is the named constant `AuditLogController.UNAUTHENTICATED_ACTOR`
  (`"unauthenticated"`), with the caller's address in `ip_address`. The follow-up issue replaces it with the signed-in
  user when AHMS-123 lands.
- **Safety while there is no permission check:** the controller exists only when
  `ahms.audit.viewer-api.enabled=true`. Default `false` in `application.yml`; `true` in `application-local.yml` and
  `application-test.yml`; staging and prod stay off. Same pattern as Swagger UI.

## Steps
1. `AuditLogFilter` validation and `q` escaping → verify: unit test `AuditLogFilterTest`.
2. CSV writing (quoting, formula guard, header) → verify: unit test `AuditCsvTest`.
3. `AuditLogQueryService.search` with filters and paging → verify: `AuditLogQueryServiceIT` (rows inserted in a
   rolled-back transaction: user filter, date range, `q`, literal `%`, paging, newest first).
4. `exportCsv` writes the export audit row first and the CSV → verify: `AuditLogQueryServiceIT` (export row with
   action `AUDIT_LOG_EXPORTED`, actor, details without the `q` text; CSV has header and matching rows).
5. Controller + property switch → verify: `AuditLogControllerIT` over HTTP (search, detail 404, CSV headers,
   400 for `from` after `to`, chain status OK), and a chain-status test with a tampered row (forged row inserted in a
   rolled-back transaction, controller method called inside it → `intact=false`, `firstBrokenId` = forged id), and a
   test that the controller bean is absent when the property is off.
6. Docs: `docs/modules/audit.md` (API group, permissions note), `docs/api/conventions.md` unchanged unless needed,
   `CHANGELOG.md` entry → verify: read diff.
7. `./mvnw -B verify` green with integration tests actually run (not skipped) → verify: read surefire/failsafe
   counts.
8. Follow-up Jira issue for the UI, `audit.view` check and real actor, blocked by AHMS-83, AHMS-123, AHMS-126:
   created as AHMS-229.

## Acceptance criteria (for review)
- C1 Search with user and date-range filters and text search, paged → API + tests.
- C2 Columns when/user/action/record/before/after, device in detail → `AuditLogEntry` + detail endpoint.
- C3 CSV export, and the export creates an audit row → `exportCsv` + test.
- C4 Chain status OK / broken at N, tested with a tampered row → chain-status endpoint + test.
- C5 No UI, no permission check (by decision); follow-up issue created; endpoints off outside local/test.

## What changed from the plan
- The first run had no Docker, so the integration tests were skipped and the PR was held. When they ran,
  `AuditLogControllerIT` showed the detail 404 had an empty body (`ResponseEntity.notFound()` skips
  `GlobalExceptionHandler`). The controller now throws `ResponseStatusException(NOT_FOUND)`, so the 404 carries the
  standard `ApiError` body.
