# Sync conflicts API

"Clashes to review" (AHMS-28, screen `/sync/clashes`). A clash is an uploaded change that needs a person: both versions are kept in `sync.conflict`, nothing is overwritten, and rows are never deleted. The upload answers that change `REJECTED` with `VERSION_CONFLICT`, `STOCK_SHORTFALL` or `MONEY_CONFLICT` ([sync-upload](sync-upload.md)).

All endpoints need `conflict.resolve`.

| Call | Result |
|---|---|
| `GET /api/v1/sync/conflicts?status=OPEN&page=0&size=20` | One page, oldest first. `status` is `OPEN` or `RESOLVED`. No field values |
| `GET /api/v1/sync/conflicts/{id}` | One clash with `deviceValues`, `serverValues` (at the clash), `currentValues` and `currentVersion` (now). `deviceValues` holds only the fields the computer sent, so a contact it did not send is never written back. Audited as `SYNC_CONFLICT_VIEWED` |
| `POST /api/v1/sync/conflicts/{id}/resolve` | `{ "choice", "deviceFields", "serverVersion", "correctionRef" }`. Audited as `SYNC_CONFLICT_RESOLVED` |

| Clash kind | Allowed `choice` |
|---|---|
| `RECORD` | `KEEP_SERVER`, `KEEP_DEVICE`, `MERGE` (with `deviceFields`). Send the `currentVersion` you looked at as `serverVersion` |
| `STOCK`, `MONEY` | `CORRECTED` only, with `correctionRef`. The owning module checks that the reference really corrects this clash. The database refuses any other resolution |

Errors: `400` wrong choice, field or correction reference; `403` may not see the record; `404` unknown, or not covered by a limited grant; `409` already resolved, or the record changed since it was read.

## Who sees what
- A **full** `conflict.resolve` grant lists every clash. Values, the record's label and resolving need the record's own permission too: for patients a full `patient.view` (and `patient.create` to change the record). Otherwise `valuesHidden` is true.
- A **limited** grant lists only clashes of records the user may see.
- With the default roles nobody holds both `conflict.resolve` and a full `patient.view`, so a patient clash is visible to Admin but cannot be settled until an admin grants both to one person (role builder). Which role should settle patient clashes by default is not decided.

## For module developers
- A `SyncChangeHandler` reports a clash by throwing `SyncConflictException(ConflictDraft)`; its work is rolled back.
- The module registers one `SyncConflictHandler` per entity name: who may see it, and either `current` + `apply` (records) or `verifyCorrection` (stock and money; it gets the clash, so it can refuse a correction that belongs to another one). One entity name covers one data scope, so the two stores need two names.
- A record handler also uses `DeviceEdits`, so a user's second offline edit of a record on one computer is not a clash with their first. Another user's edit on that computer, or an edit with a higher `seq` than the change being applied, is not part of the run (AHMS-273).
- Today only patients have a handler (`patient.update`). Pharmacy, stores and billing add the stock and money handlers with their own issues; until then those kinds are proven by test handlers only.
