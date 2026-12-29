# AHMS-146: report framework (design and plan)

**Goal:** a report runner based on ADR-0003 with range 7/30/90/custom, screen, PDF and CSV in English, Sinhala and Tamil, the scope filter inside every report query, and an audit row plus print-log entry for every export and print. Done when a sample report renders in three languages with scope enforced.

**Sources:** the Jira issue; the system plan (checked: nothing here contradicts it; CSV comes from the Jira issue, the plan does not mention it); ADR-0003; Q33 is an unapproved standard default, so the framework does not depend on the report list.

## Design
| Topic | Decision |
|---|---|
| Sample report | Store stock movements (`pharmacy.stock_ledger`): real tables, a date and a row-level store scope |
| Permission | New key `report.view` opens the area (Admin, Pharmacist, Cashier, both store keepers); each report checks its own keys. `dayprint.print` must not depend on it (AHMS-151) |
| Scope | A report only describes its query; `ReportRunner` wraps it in the report's `ReportScope`. A store needs level and view key |
| Print log | New `audit.print_log`, append-only; written with the audit row before the file is returned. No FK to the audit table |
| Words | Server-side bundles; one font per language; cells reach the template as text |
| Limit | `ahms.reports.max-rows`, refused and never cut |
| CSV | Shared `CsvWriter`: formula guard on text, numbers plain, UTF-8 mark |

## Steps (test first)
1. Jars, fonts and the one extension file to main resources → `PdfSpikeTest` passes.
2. No XML from the API → `ReportApiIT`.
3. `CsvWriter` → `CsvWriterTest`, `AuditCsvTest` unchanged.
4. `ScopeSql.storeReadIn` → `ScopeSqlIT`.
5. `report.view`, `V037` → `IdentitySchemaIT`, `roles.test.ts`.
6. `audit.print_log`, `V038`, `PrintLogService` → `PrintLogIT`.
7. Period, language, bundles → `ReportPeriodTest`, `ReportTextTest`.
8. Definition, scope, runner, sample report → `ReportApiIT`, `ReportScopeArchTest`.
9. PDF template → `ReportPdfTest`, pages looked at.
10. Service and endpoints → `ReportApiIT`, `ReportLimitIT`.
11. Screen → `ReportsPage.test.ts`.
12. Packaged jar: export in three languages.
13. Docs.
14. Verify, browser check, security review, review loop.

## What changed from the plan
- An HTTP client fix was needed: the error body of a file request arrives as a `Blob` and was dropped.
- `ReportScopeIT` and `ReportApiIT` became one class, `ReportApiIT`.
- JSON-only is enforced for the whole API (`JsonOnlyConfig`).
- The browser check did not run: no Chrome extension was connected.
