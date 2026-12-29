# Sync pull API

`GET /api/v1/sync/changes?deviceId=REC1&since=<cursor>` sends a computer what changed since its last pull (AHMS-19). Source: [PLAN] Offline ("the computer pulls down what others changed") and the Q3 standard default (not yet approved by the hospital, AHMS-161).

Leave `since` out the first time. A computer pulls after its queue has uploaded ([sync-upload](sync-upload.md)), and again while `hasMore` is true.

## Response (200)
`{ "cursor", "reset", "hasMore", "window": { "historyMonths", "from" }, "changes": [ { "entity", "id", "data" } ], "snapshots": { "referenceData", "settings" } | null }`

| field | meaning | device action |
|---|---|---|
| `cursor` | opaque | store it with the page, send it as `since` next time |
| `reset` | what this user may hold, or the window, has changed (or the database was restored to before the cursor) | drop the stored records **before** applying this page |
| `changes` | records as they are now; `patient` data has the shape of `GET /api/v1/patients/{id}` without `age` (work it out from `dateOfBirth`) | insert or replace by `entity` + `id`. The same record can arrive again |
| `window.from` | records unchanged since before this are not sent | may drop its own older records |
| `snapshots` | every reference list (inactive items included) and the settings in force; `null` when unchanged | replace the stored copy |

`400 VALIDATION_FAILED` for a cursor the server did not write. `401` without sign-in. `403` for an unregistered or revoked device.

## Rules
- **Scope:** patients go only to a full `patient.view` grant, as for online reading ([patient-records](patient-records.md)). A limited grant gets reference data and settings only. Scope is checked on every pull; the cursor grants nothing.
- **Settings:** every signed-in user gets the values in force (not proposals, history or who changed them), because offline screens work by these rules. Of the `SECURITY` group only `security.idle_timeout` is sent.
- **Restore:** each change version has a random token (`sync.change_version`) that the cursor carries, so a restored server answers an older cursor with `reset`, even after it has handed out the same numbers again.
- **Window:** patients registered or changed in the last `offline.history_months` months (12). If the setting is unset, no records are sent. **Stand-in:** Q3 says "admitted, seen in the last 12 months, and today's appointments"; the window does not use visits yet (`opd`, AHMS-84, has the tables) and there are no admissions, so a long-standing patient with no recent change to their own record is not kept offline until AHMS-256 adds those rules.
- **Page size:** `ahms.sync.pull-page-size` (100).
- **Audit:** a pull that returns records writes `SYNC_PULLED` (user, device, address, number of records).

## Adding a kind of record
1. The owning module adds a `SyncRecordFeed` bean: name, who may hold it, how to load one.
2. Its migration adds deferred triggers that call `sync.mark_change(<name>, <id>)` on every insert and update, and marks the rows already there (see `V018`).

Records are never deleted, so the feed has no delete message; a record stops being used through its status.

## Not done here
The client half (storing pages in the encrypted local store of AHMS-156, applying `reset`, a test with two real clients) is AHMS-256.
