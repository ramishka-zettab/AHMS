# AHMS-156: Client encrypted local store and outbox

Design, scope and open decisions: [spec](../specs/2026-12-29-ahms-156-local-store-outbox-design.md). Written for its recommended answers.
Decisions 1, 2, 4 and 6 were settled on 2026-12-29, all as recommended.

Two PRs, both `AHMS-156: ...`. The issue is Done after the second.

- **PR 1, store and queue** (steps 1 to 10): saves encrypted, survives a kill, uploads on reconnect.
- **PR 2, working after an offline restart** (steps 11 to 15).

Every step is test first. Paths are under `frontend/` unless they start with `docs/`.

**Running checks.** This machine has no system npm or JDK. npm was fetched into the session scratchpad and checked against the registry checksum;
CI runs the full checks.

## PR 1

1. **Dependency (done).** `fake-indexeddb` 6.2.9 in `devDependencies`, exact version → verify: `npm ci` passes in CI; the runtime `dependencies` are unchanged.
2. **`src/core/offline/crypto.ts`**: derive, wrap, unwrap, encrypt and decrypt JSON → verify: round trip; wrong password refused; a changed byte or a row
   moved to another key refused; two encryptions of the same value differ; the unwrapped key cannot be exported.
3. **`src/core/offline/db.ts`**: open version 1, the five stores, one helper that writes with `strict` and resolves on `complete` → verify: an aborted
   transaction rejects and leaves nothing.
4. **`device.ts` and `counterStore.ts`** → verify: a counter continues after closing and reopening; 20 calls at once give 20 numbers; the existing
   `tempNumber` tests also pass on it.
5. **`vault.ts`**: create, open, close, re-wrap → verify: opens with the password only; closed means every read and write is refused; re-wrap with the
   previous password keeps old entries readable; a new vault is refused while that user has `PENDING` entries; user B cannot read A's records.
6. **`localStore.ts`**: get, put, list, remove, swap an exact value → verify: a dump of the whole database contains none of the test name, phone or
   payload text (**issue step 1**); the swap leaves a number inside longer text alone.
7. **`outbox.ts`** → verify (**issue step 2**): every entry has UUID, entity, payload, `created_at` and status; parallel adds give `seq` without gaps; a
   failed add uses no number; closing and reopening keeps order and content; `UPLOADED` drops the payload, `REJECTED` keeps it.
8. **`uploader.ts`**, with its own API file → verify: one test per row of the spec's answer table, and: batches of 25 in order; stops at another user's
   entry; sends nothing when the user changes between building and sending; nothing while locked; a lost answer then a resend settles once; a
   **401 for a disabled user leaves every entry `PENDING`**; two uploaders at once send once; no payload in any console output.
9. **Wire it up.**
   - `core/auth/authStore.ts`: open the vault after an online sign-in or unlock, close it at lock and sign-out, come back locked after a reload when the
     computer is registered. → verify: existing auth tests pass unchanged; new tests for each case, and nothing changes on an unregistered computer.
   - `StoreKeyPrompt.vue` for the previous password → verify: component test for re-wrap, wrong password and "forgotten" with and without waiting entries.
   - Move `useOnline` to `core/offline/`, leaving a re-export in `modules/settings/` because AHMS-137 may import it. → verify: type check.
   - `useOfflineAction.ts` → verify: one test per cell of the mode table and per `blockedReason`; a double click saves one entry.
   - `modules/sync/DeviceSetupPage.vue` at `/admin/this-computer` → verify: page test for success, name taken (409), API switched off (404), offline,
     refused storage; no access without `settings.edit`; the credential is never shown or logged.
   - `modules/sync/OfflineSamplePage.vue`, routed only when `__OFFLINE_SAMPLE__` is set in `vite.config.ts` (off in production mode) → verify (**issue
     step 3**): page test; a production build does not contain the route.
   - Texts in `en`, `si` and `ta` (Sinhala and Tamil are drafts for the reviewers, Q7) → verify: `locales.test.ts`.
10. **Kill test and close PR 1.**
    - `offline-e2e/kill-restart.test.mjs`, run by `npm run test:offline`: Node's test runner starts Chrome (`CHROME_PATH`) on a temporary profile, a build with
      the sample screen, and a stub of the upload API. Sign in, go offline, save three, SIGKILL Chrome, restart, reconnect, sign in → verify (**issue
      step 4**): three entries intact, each received once, in order, with `seq` 1 to 3; no profile file contains the patient's name.
    - CI: a step in the frontend job, with the AppArmor `sysctl` line the backend job already uses for Chrome → verify: green in CI, and red when the
      `strict` write is replaced by a no-op (try once, do not commit).
    - Docs: `docs/modules/sync-device.md`, `docs/api/temp-numbers.md`, `docs/api/sync-pull.md`, `docs/api/auth.md`, `CHANGELOG.md`; ADR-0002 2(b), the
      cleared-store warning and the kill result (status stays Proposed) → verify: links resolve.
    - Tests, lint and build; `/security-review` (auth and personal data); then the review-fix loop → verify: a clean last round and green CI.

## PR 2

11. **Offline sign-in and unlock.** Cache the profile in the vault. Fall back only on no answer or 5xx; add an offline session to the auth store → verify: offline
    unlock works and a wrong password does not; **a 401 never falls back**; a user new to this computer is refused with a clear text;
    signing out offline works; cached permissions still guard the routes.
12. **Reconnect.** Probe with an unauthenticated call to an `/api` path (any answer below 500 means reachable), then lock for the password →
    verify: `online` without a reachable server does not lock; form content survives; upload starts after the unlock.
13. **Service Worker**: `src/sw/` plus a small plugin in `vite.config.ts` that writes the file list; registered in production builds only → verify: unit tests
    that `/api` and non-GET requests are passed through, old caches are removed, and no `skipWaiting` is used; `sw.js` in `dist` lists every other file.
14. **Manifest** and a plain icon → verify: Chrome reports no installability errors.
15. **Extend the kill test**: restart **while offline** with the web server stopped, sign in offline, add a fourth entry, reconnect → verify: four entries arrive once,
    in order. Then docs, changelog, `/security-review` and the review loop as in step 10.

## Shared files

AHMS-137 (in progress) also edits `app/router.ts`, `app/menu.ts` and the three locale files. It does not touch `package.json`, `core/auth` or the
lock. Rebase on `dev` before opening each PR. No migration is added here, so its `V022` does not clash.

## Follow-up in Jira: AHMS-260

- Backend: upload names who entered each change; permission and audit follow that person; the device credential is checked; key recovery
  is decided. Blocks AHMS-250.

## What changed from the plan (PR 1)

- Two small files the plan did not name: `core/offline/uploadService.ts` (the app's one uploader and its triggers) and `modules/sync/deviceApi.ts`.
- **This computer** also has a menu entry (`settings.edit`), so it can be reached; the Admin menu expectation in `roles.test.ts` gained that item.
- The vault keeps the username only. The cached display name, roles, permissions and idle time arrive with offline sign-in (step 11).
- `outbox.add`: encryption must finish before the transaction, so the number is read, the entry encrypted, and the number checked again inside the
  transaction (retried if another tab took it).
- A computer that is already set up refuses a second registration, so its upload numbers never restart.
- HTTP answers the spec's table does not name: other 4xx need attention; 408 and 429 are retried. The last upload time is that of the last batch the
  server took whole.
- Kill test: it also writes one unencrypted value and requires the file search to find it, so "no name on disk" cannot pass by searching wrongly. The
  "no-op write" trial removed the outbox write; the test went red at the save step (before the kill), so it does not tell `strict` from `relaxed`.
- Not run here: CI, `/security-review` and the review-fix loop (they need the PR).
- Rebased on `dev` after AHMS-31's first part landed: `useOnline` had already moved to `core/useOnline.ts`, so it was not moved to `core/offline/`, and
  **This computer** uses the shared `NeedsConnection` block (added to the router's list) instead of its own offline message.
- After the security review: a forgotten password keeps the old wrapped key in the vault (`retired`); each vault has a `keyId`, checked in the
  transaction that saves an entry or a record, so a tab holding a replaced key locks instead of writing what nobody can read; the sample screen is
  in the dev server, tests and mode `offline-test` only, not in every non-production build.

## What changed from the plan (PR 2)

- AHMS-257 (server-side lock) landed after the plan. An offline session holds no tokens: those of an earlier server session are dropped and a
  sign-out is sent for them, so a later reconnect always starts with the password.
- Sign-in gives up after 15 seconds, so a server that hangs also counts as no answer.
- The probe counts only a refusal (400 to 499), not any answer below 500: a success comes from something else, such as a captive portal. A
  sign-in or renewal answered with a success that is not a session likewise counts as no answer.
- The probe is `GET /api/v1/auth/probe`, which no controller serves. The lock it leads to is repeated after 15 s, doubling to 5 min, if the unlock
  stayed offline.
- The waiting-room screen signs out of an offline session once the server answers, because it has no lock overlay.
- Added: the lock screen says why it is locked (reload, reconnect or inactivity); the reason survives further reloads.
- A vault made before this change has no cached profile, so its user must sign in online once more before offline sign-in works.
- The Service Worker and its build plugin are plain JavaScript (`src/sw/sw.js`, `plugin.js`), because the app has no Node types and the tests run
  the file that ships. Vitest now also picks up `src/**/*.test.js`.
- The kill test's original case is unchanged in what it asserts; the offline restart is a second case on a fresh profile, next to checks of the
  installability and of the file list.
