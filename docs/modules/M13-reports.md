# M13 · Reports & day-end print

- **Jira epic:** AHMS-14
- **Sprint(s):** S9, S10
- **Owner:** M3

## Purpose
Reports, exports and prints in English, Sinhala and Tamil, filtered by the same scope as the screens. AHMS-146 built the framework and one sample report; the operational (AHMS-148) and financial (AHMS-23) reports and the evening print (AHMS-151) are not built.

## Screens
`/reports`: choose a report, a period and see it; download PDF or CSV; print. Users with `report.view`. Needs a connection.

## API group
`/api/v1/reports`, see [api/reports.md](../api/reports.md).

## Entities
No tables of its own: a report reads its module's tables. The print log is `audit.print_log` ([database.md](../database.md)).

## Rules
- A report never runs SQL. It implements `ReportDefinition` in the module that owns the tables; `ReportRunner` runs the query inside the report's `ReportScope`. `ReportScopeArchTest` keeps it so.
- The filter cannot see inside a subquery or a total computed by the report's own query, so **every report needs its own negative scope test**, on screen, PDF and CSV.
- Every view is audited. Every export and print is audited and logged before the file is sent. A print entry means a print was asked for, not that paper came out.
- One language per report, one font per language. Typed text in another script (a Sinhala name in an English report) is not covered yet: a report that prints such text must handle it.

## How to add a report
1. A `@Component` implementing `ReportDefinition` in the module that owns the tables. Its select must output the scope column. Load `ahms-domain-rules`.
2. A `.jrxml` in `resources/reports`, every text using the `base` style, one field per column key.
3. `report.<code>.title`, `column.<key>` and any other words in all three `reports_*.properties`.
4. A new kind of scope is a new factory in `ReportScope`, with a test.
5. Tests: scope (negative), PDF in three languages, export logged. The screen needs no change.

## Settings used
`ahms.reports.max-rows` (engineering limit, not a hospital value). Store names come from `pharmacy.stock_location`; its Sinhala and Tamil names are empty today, so English is shown.

## Offline mode
Needs a connection (Q3: hospital-wide reports).

## Charges emitted
None.

## Permissions
`report.view` opens the area. `store-stock-movements` needs `store1.view` or `store2.view` and the store level (limited is enough to read). `dayprint.print` is separate: the evening print (AHMS-151) must not require `report.view`, because Reception and Nurse print it.

## Open decisions
Q33 (which reports), Q34 (day-end print), Q7 (translation sign-off).
