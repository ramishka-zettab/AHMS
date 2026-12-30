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

## Held changes (AHMS-273)
Offline entries whose author could not upload them, kept sealed until an administrator decides ([how they arrive](sync-upload.md#held-changes-ahms-273)). All calls need a **full** `conflict.resolve` grant (by default ADMIN); a limited grant gets `403`. The sender and the author of an entry may not open or decide it (`403`). The reviewer sees what is in the entry, including patient details they could not otherwise see (the project owner's decision, 2026-12-30), so every opening is audited.

| Call | Result |
|---|---|
| `GET /api/v1/sync/held?page=0&size=20` | One page of the open rows, ordered by computer and number. No content of the entries |
| `GET /api/v1/sync/held/{id}` | `{ "entry", "payload", "cannotOpen" }`. Audited as `SYNC_HELD_VIEWED` each time. `cannotOpen` (no key for the copy, or damaged): such a row can only be refused |
| `POST /api/v1/sync/held/{id}/approve` | Applies the entry as its author |
| `POST /api/v1/sync/held/{id}/refuse` | Refuses it for good. The sealed copy is kept |

**Screen:** the **Waiting for approval** panel on `/sync/clashes`. It is hidden from a limited grant. It reads an entry only when the person presses **Open** (so nothing is audited by looking at the list), shows every value of the content (one it does not know appears under its own name), and asks for confirmation before approving or refusing. For a `patient.update` it says what approval does with a field the entry leaves out: email, address and city are cleared (address and city not both), the emergency contact is kept. A walk-in's doctor is named when the reviewer has `user.manage`, else shown by number. It needs a connection.

A row is `{ "id", "deviceId", "seq", "changeType", "authorId", "authorName", "senderId", "senderName", "eventAt", "enteredAt", "receivedAt", "related", "alreadySettled", "mayDecide" }`. Author, type and times are what the copy says: **not verified** (anyone on the computer can seal an entry in another's name). `related` lists the other open rows with the same number or key on that computer: at most one of them can be applied. `alreadySettled` means the number or key is settled, so the row can only be refused. A time outside the accepted window is null.

Both decisions answer `200` with `{ "id", "status", "code", "entityId" }`:

- `APPROVED`: applied. `entityId` is the record. With a `code` (`VERSION_CONFLICT`, `STOCK_SHORTFALL`, `MONEY_CONFLICT`) the module found a clash: nothing was changed, and it is in the clash review above.
- `REFUSED`.
- `OPEN`: nothing was done; `code` says why. `FORBIDDEN` (the author lacks the permission or scope), `VALIDATION_FAILED` or a module's own code, `UNKNOWN_CHANGE_TYPE`, `INVALID_TIME`, `CANNOT_OPEN`, `AUTHOR_UNKNOWN` (no such account), `WAITS_FOR_EARLIER` (it uses the temporary number of a held registration: approve that first), `SEQUENCE_ALREADY_USED` or `IDEMPOTENCY_KEY_REUSED` (settled by another entry: refuse it).

`404` unknown row; `409` the row is no longer open (also for `GET /{id}`).

**Approval** applies the change as the **author**, with the permissions and data scope the author's account has now, also when the account is disabled. The approver's rights are never used. It runs the same steps as an upload, in one transaction under the computer's lock: module rules, temporary numbers, the idempotency row (`user_id` = author), the clash review and the duplicate checks. Module audit rows and `SYNC_CHANGE_APPLIED` name the author and no address; the latter also carries `sentBy` and `approvedBy`. The decision is audited as `SYNC_HELD_APPROVED` or `SYNC_HELD_REFUSED` under the reviewer, with references only.

## For module developers
- A `SyncChangeHandler` reports a clash by throwing `SyncConflictException(ConflictDraft)`; its work is rolled back.
- The module registers one `SyncConflictHandler` per entity name: who may see it, and either `current` + `apply` (records) or `verifyCorrection` (stock and money; it gets the clash, so it can refuse a correction that belongs to another one). One entity name covers one data scope, so the two stores need two names.
- A record handler also uses `DeviceEdits`, so a user's second offline edit of a record on one computer is not a clash with their first. Another user's edit on that computer, or an edit with a higher `seq` than the change being applied, is not part of the run (AHMS-273).
- Today only patients have a handler (`patient.update`). Pharmacy, stores and billing add the stock and money handlers with their own issues; until then those kinds are proven by test handlers only.
