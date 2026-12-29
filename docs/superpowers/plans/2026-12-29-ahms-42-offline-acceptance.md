# AHMS-42: offline acceptance test (SC3)

**Goal:** SC3 (nothing lost or doubled) runs automatically in CI against the real backend, and later modules can reuse it.

**Approach:** the AHMS-156 kill test already drives Chrome with Node only. Its browser driver moves to a shared harness.
A second test uses it with a server that serves the built app and passes `/api` to a running backend with PostgreSQL,
so stopping that server is the outage. No new dependency.

| Step | Verify |
|---|---|
| 1. Move the driver and helpers to `frontend/offline-e2e/harness.mjs` | `npm run test:offline` still passes |
| 2. `frontend/offline-e2e/sc3.test.mjs`: set up computer, offline, 3 registrations, kill, restart offline, reconnect, one lost reply, check the server | `npm run test:sc3` passes against a backend on an empty database, and fails if the server check is wrong |
| 3. CI job that starts PostgreSQL and the backend jar and runs it | job green on the PR |
| 4. `ahms-testing` skill describing the harness (AHMS-62 extends it) | skill file present |
| 5. Manual script: drop what AHMS-156 has delivered, check names against the screens | read against `en.json` and the pages |

## What changed from the plan

- The skill covers only the offline harness; AHMS-62 adds the rest.
- The test does not fire the browser's `online` event: it waits for the app's own server probe, as when only the router's line is cut.
