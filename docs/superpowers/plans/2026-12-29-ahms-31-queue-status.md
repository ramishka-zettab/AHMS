# AHMS-31 part 3: this computer's queue, header states and overdue warning

Builds on the local store and uploader from AHMS-156 part 1.

## Decisions
- The header pill and the overdue warning are for every signed-in user; the queue list on `/sync` keeps `sync.status.view`.
- Overdue: the oldest waiting change was saved `offline.upload_warning` hours ago or more. Entries get a plain
  `savedAt` in their header, because the save time in the body can be read only by the user who made it.
- The hours come from `GET /api/v1/sync/upload-policy` (any signed-in user; only the number) and are kept in the device
  row, so the warning works offline. Never fetched means no warning, not an assumed 4.
- The queue shows the type of the signed-in user's own changes only, never their content.

## Steps
1. Endpoint -> verify: `UploadPolicyIT` (signed in without grants gets the setting, anonymous gets 401).
2. `savedAt`, hours in the device row, `useLocalStatus` -> verify: unit tests, time-shifted at the limit.
3. Header pill and overdue banner -> verify: component tests for each state.
4. Queue, last upload and state on `/sync` -> verify: page tests.
5. Save offline, reconnect, upload through the mounted app -> verify: one test from the sample screen to the pill.
6. Lint, tests, build, `./mvnw verify`, security review, browser check.

Not in scope: offline sign-in and the Service Worker (AHMS-156 part 2).
