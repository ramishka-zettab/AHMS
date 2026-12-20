# AHMS-25: Temporary numbers and remapping

Jira: AHMS-25 (M02, S2). Depends on AHMS-149 (number sequences) and AHMS-157 (sync upload), both merged.
Source: [PLAN] Offline table; Q8 default (owner approved building on it, 2026-12-19). C5 (AHMS-160) is open: the
temp number carries the device short name (`TMP-REC1-0001`), which is the Q8 default.

## Scope and what it leans on

AHMS-156 (local store and outbox) and AHMS-49 (patient registration API) are not built yet. So this task builds the
parts that stand on their own and a hook the later tasks plug into:

| Issue step | Built here | Left to the later task |
|---|---|---|
| 1. Client temp-number generator | `frontend/src/core/offline/tempNumber.ts`: per device and document type, over a counter store | The IndexedDB counter store (AHMS-156) |
| 2. Allocate on upload, `sync.temp_number_map`, rewrite later changes | `TempNumbers` service, `V013` table, rewrite of every later change from the same device inside `SyncUploadService` | The `patient.register` handler (AHMS-49) calls `TempNumbers.map(...)` |
| 3. "TMP → PID" banner with audit row | API `GET/POST /api/v1/sync/temp-numbers`, `TempNumberBanner.vue`, audit rows | Placing the banner in the patient header (patient screens) |
| 4. Post-upload check hook | `PostUploadCheck` bean interface, called after each applied change commits | The duplicate check (AHMS-56) implements it |

## Decisions

- A reference is rewritten only when a payload string value equals a mapped temp number exactly (never a part of
  text, never a key). The mapping is per device, so two computers can reuse a number without a clash.
- The payload hash used for idempotency is taken before rewriting, so a repeat of the same change still matches.
- The mapping row is written by the module handler in the change's own transaction, so a refused change leaves no
  mapping.
- The post-upload hook runs after the change commits and never fails the upload: its errors are logged (class only).
- Reading the pending mappings needs `patient.view`; marking printed documents as reissued needs `patient.create`.

## Steps (each with its check)

1. `TempNumberRewriter` (pure) → verify: `TempNumberRewriterTest`.
2. `tempNumber.ts` generator → verify: `tempNumber.test.ts`.
3. `V013__sync_temp_number_map.sql`, `TempNumbers` service, audit rows → verify: `TempNumbersIT` (CI, needs PostgreSQL).
4. Wire the rewrite and the hook into `SyncUploadService` → verify: `TempNumberSyncIT`: an offline patient and an
   offline visit both map correctly; the hook is called.
5. `TempNumberController` → verify: `TempNumberControllerIT`; `EndpointGuardArchTest` stays green.
6. Frontend api, banner and three languages → verify: component and api tests, `locales.test.ts`.
7. Docs, CHANGELOG → verify: read through.
