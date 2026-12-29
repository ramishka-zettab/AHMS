# AHMS-28: conflict detection and clash review

Sources: the Jira steps, system plan "Offline" ("both versions are kept and a person decides; money and stock are never overwritten automatically"). Prototype v10 has only a "Clashes to review" count, no design for the screen. Q3 is a standard default, not approved; nothing here depends on its values.

## Decisions
- A clash answers the upload as `REJECTED` with a code (`VERSION_CONFLICT`, `STOCK_SHORTFALL`, `MONEY_CONFLICT`), so clients of AHMS-157 keep working. The clash row is written in the same transaction as that answer.
- Modules plug in through `SyncConflictHandler`. `patient.update` is the first record change that is version-checked. No stock or money module exists yet, so those kinds are proven with test handlers.
- A computer's own earlier offline edits are not a clash with its later ones (`sync.device_edit`).
- A stock or money clash closes only when the owning module verifies the correcting transaction; the database refuses any other resolution.
- Values are shown only to someone who may see that record (patients: full `patient.view`); others with full `conflict.resolve` see that a clash exists.

## Steps
1. Migration `V023` (`sync.conflict`, `sync.device_edit`) → verify: `SyncConflictIT`, database refuses delete and money/stock merge.
2. Upload records clashes → verify: version mismatch and stock shortfall tests; replay makes one row.
3. `patient.update` handler → verify: applied when current, clash when stale, own edits chain.
4. List, detail, resolve API with `conflict.resolve` and audit → verify: negative tests.
5. Screen "Clashes to review" → verify: `ClashReviewPage.test.ts`.
6. Docs and changelog.

## What changed from the plan
- The migration is `V023`: AHMS-137 merged first with `V022`.
- The screen is also on the needs-a-connection list added by AHMS-31.
