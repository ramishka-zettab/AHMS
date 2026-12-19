# AHMS-229 plan: audit log screen

**Already done by AHMS-126 (checked in code and tests):** `@PreAuthorize audit.view` on `AuditLogController` (IT `signedInUserWithoutAuditViewIs403...`), export actor = `principal.userId()`.

**Built here**
1. `frontend/src/modules/audit/auditApi.ts` (search, chain status, CSV blob, Colombo day range to instants) → verify: `auditApi.test.ts`.
2. `AuditLogPage.vue`, route `/admin/audit` (`meta.permission = audit.view`), menu entry with the same key, en/si/ta text → verify: `AuditLogPage.test.ts`.
3. Test that the export row's user is the signed-in user → verify: `AuditLogControllerIT`.
4. Decision on `ahms.audit.viewer-api.enabled`: stays off in staging/prod until AHMS-123 → verify: `docs/modules/audit.md`, `application.yml` comment.

**What changed from the plan:** nothing yet. Device id on export is not recorded: no source until sign-in (AHMS-123).
