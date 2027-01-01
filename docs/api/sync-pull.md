# Sync pull API

`GET /api/v1/sync/changes?deviceId=REC1&since=<cursor>` sends a computer what changed since its last pull (AHMS-19). Source: [PLAN] Offline ("the computer pulls down what others changed") and the Q3 standard default (not yet approved by the hospital, AHMS-161).

Leave `since` out the first time. A computer pulls after its queue has uploaded ([sync-upload](sync-upload.md)), and again while `hasMore` is true.

## Response (200)
`{ "cursor", "reset", "hasMore", "window": { "historyMonths", "from" }, "changes": [ { "entity", "id", "changedAt", "data" } ], "snapshots": { "referenceData", "settings", "modules" } | null }`

| field | meaning | device action |
|---|---|---|
| `cursor` | opaque | store it with the page, send it as `since` next time |
| `reset` | what this user may hold, or the window, has changed (or the database was restored to before the cursor) | drop the stored records **before** applying this page |
| `changes` | records as they are now; `patient` data has the shape of `GET /api/v1/patients/{id}` without `age` (work it out from `dateOfBirth`) | insert or replace by `entity` + `id`. The same record can arrive again |
| `window.from` | records unchanged since before this are not sent | drop stored records whose `changedAt` is older |
| `snapshots` | every reference list (inactive items included) and the settings in force, and each module's own list under `modules` (see below); `null` when unchanged | replace the stored copy |

`400 VALIDATION_FAILED` for a cursor the server did not write. `401` without sign-in. The header `X-Device-Credential` carries the computer's secret, as for [upload](sync-upload.md). `403` when it is missing or wrong, or belongs to another or a revoked computer.

## Rules
- **Scope:** patients go only to a full `patient.view` grant, as for online reading ([patient-records](patient-records.md)). A limited grant gets reference data and settings only. Three exceptions among the module lists below. `bedBoard` holds the patients in the beds of the user's own wards, like the screen it serves ([data scope](../security/data-scope.md#bed-board-ahms-79)). `therapySessions` holds the patients of the therapist's own sessions, like the screen it serves ([data scope](../security/data-scope.md#therapy-sessions-ahms-65)). `prescriptionEntry` holds the name and PID of today's visits and goes to a full `prescription.enter` grant, with or without `patient.view` ([owner decision 2026-12-30](../security/data-scope.md#prescription-entry-ahms-116)). Scope is checked on every pull; the cursor grants nothing.
- **Settings:** every signed-in user gets the values in force (not proposals, history or who changed them), because offline screens work by these rules. Of the `SECURITY` group only `security.idle_timeout` is sent.
- **Restore:** each change version has a random token (`sync.change_version`) that the cursor carries, so a restored server answers an older cursor with `reset`, even after it has handed out the same numbers again.
- **Window:** patients registered, changed, booked or seen in the last `offline.history_months` months (12): a booking or visit counts as a change of the patient (`V036`). If the setting is unset, no records are sent. An hourly job (`ahms.sync.todays-appointments-cron`) also marks the patients with an appointment today that is not cancelled, once a day each, so a booking made before the window still counts on its day (AHMS-272). Admitted patients are kept too (Q3): an admission or discharge counts as a change of the patient (`V050`), and a second hourly job (`ahms.sync.admitted-patients-cron`) marks those still admitted once a day, so a stay longer than the window keeps them. There is one kind of record, so no setting chooses kinds.
- **Page size:** `ahms.sync.pull-page-size` (100).
- **Audit:** a pull that returns records, or sends a module list naming patients, writes `SYNC_PULLED` (user, device, address, `records` = changed records, `snapshotRecords` = patients in the module lists sent). Counts only. The module lists are not sent one by one: when anything in `snapshots` changes, all of them are sent again, and the patients in them are counted and audited, also when their own list is unchanged. When nothing changes, nothing is sent or audited.

## Adding a kind of record
1. The owning module adds a `SyncRecordFeed` bean: name, who may hold it, how to load one.
2. Its migration adds deferred triggers that call `sync.mark_change(<name>, <id>)` on every insert and update, and marks the rows already there (see `V018`).

Records are never deleted, so the feed has no delete message; a record stops being used through its status.

## Module lists
A module may keep a short list on every computer (`SyncSnapshot` bean). It is sent in full when it changes, and as
`null` to a user who may not hold it, which empties the computer's copy. A list that names patients says how many in
`SyncSnapshot.patientRecords`, so that sending it is audited.

| name | content | who |
|---|---|---|
| `opdDoctors` | `{ date, doctors: [{ doctorId, name, title, room, waiting, sessions: [{ weekday, from, to }], leave: [{ from, to }] }] }`: active doctors, weekly sessions, leave from today on (dates only), waiting count as of `date` | `appointment.manage` |
| `prescriptionEntry` | the answer of `GET /api/v1/prescriptions/entry-data` ([prescriptions](prescriptions.md)): today's visits with patient name and PID, doctors, medicines, today's paper numbers | full `prescription.enter` |
| `registrationRules` | `{ phoneDigits, adultAgeYears }` from `patient.registration_rule`, and `notice`, the current privacy notice | `patient.create` |
| `bedBoard` | the answer of `GET /api/v1/ipd/bed-board` ([beds](beds.md)) | `bed.allocate` |
| `therapySessions` | `[{ date, sessions }]` for today and tomorrow: the signed-in therapist's own sessions, as `GET /api/v1/treatment/sessions/mine` answers them ([therapy sessions](therapy-sessions.md)) | `therapy.session.record` |

## On the computer (AHMS-256)
`frontend/src/core/offline/pull.ts`. A pull follows each upload run (sign-in, unlock, reconnect, after a save); there is no timer, so a computer hears of others' changes at its next such moment. It does not run while the signed-in user has entries waiting. Each page is stored with its cursor in one transaction, encrypted under that user's key; `changedAt` stays readable so old records can be dropped. `reset` and the window drop only pulled records. A failed pull keeps what it has and is tried again at the next of those moments.

The registration screen's dropdowns use the pulled reference data when the server cannot be asked. Not done: no screen reads the other pulled records yet (offline search); only the development sample page lists them.
