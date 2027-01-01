---
name: ahms-testing
description: Use when writing or running an offline or acceptance test in AHMS: a module action that must work without a connection, SC3 (nothing lost or doubled), or the browser harness in frontend/offline-e2e
---

# AHMS testing: the offline harness

SC3 is the standard offline test: **work offline, reconnect, and nothing is lost or doubled.** Every module that saves
offline adds its action to it. (AHMS-62 extends this skill to testing in general.)

## Files

| File in `frontend/offline-e2e/` | What it is | Run |
|---|---|---|
| `harness.mjs` | Builds the app, serves it, drives a real Chrome: kill, restart, server stop and start | (imported) |
| `kill-restart.test.mjs` | Client only, stubbed API: encryption on disk, installability, service worker | `npm run test:offline` |
| `sc3.test.mjs` | SC3 against a real backend and database | `npm run test:sc3` |

Both run in CI. The manual counterpart is [docs/testing/sc3-offline-manual.md](../../../docs/testing/sc3-offline-manual.md).

## Running SC3 locally

Needs Chrome (`CHROME_PATH` if it is not in the usual place) and a backend over a **throwaway** database, started with
`AHMS_SYNC_DEVICE_API_ENABLED=true`, `OFFLINE_RECOVERY_KEY` and a first admin. The run adds five users, a doctor's
schedule, four computers, patients, visits, a therapy with its package and session, and two wards.

```bash
cd frontend
AHMS_SC3_API_URL=http://localhost:8080 AHMS_SC3_ADMIN_USERNAME=... AHMS_SC3_ADMIN_PASSWORD=... npm run test:sc3
```

Never point it at a shared or real database, and never commit the credentials.

## Adding a module's offline action

1. Add the action where `sc3.test.mjs` saves its entries, with invented data that is new on every run.
2. Extend `checkServer` with what the server must then hold, counted: **exactly one** of each, not "at least one".
3. Break it once on purpose (drop or change the upload in `forward`) and see the test fail.
4. Add the same action and check to the manual script.

`ACTIONS` holds patient registrations saved through `/dev/offline-sample`. An action done on its own screen is a second
`test()` in the file with its own save step and server check, as the walk-in check-in is (`click`, `fill` and `pick` drive
the screen). Use the harness's helpers (`setUp`, `startChrome`, `signIn`, `setUpComputer`,
`saveEntry`, `stopServer`, `startServer`, `until`) instead of new ones.

## Rules

- Never weaken a count, or add a retry around an assertion, to get a pass.
- A test that stops the server must assert that nothing reached it while it was down.
