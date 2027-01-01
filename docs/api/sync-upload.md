# Sync upload API

`POST /api/v1/sync/upload` takes the changes a computer made while offline (AHMS-157). Source: [PLAN] offline cards and the Q3 answer ("upload in small parts that resume after a drop").

## Request
The header `X-Device-Credential` carries the secret the computer got when it was registered (AHMS-260).

```json
{ "deviceId": "REC1",
  "changes": [
    { "seq": 12, "idempotencyKey": "6f1c...", "type": "patient.register",
      "eventAt": "2026-12-18T08:00:00Z", "enteredAt": "2026-12-18T08:05:00Z", "payload": { }, "enteredBy": "7", "previousSeq": 9 } ] }
```
- `seq`: the device's own running number, 1, 2, 3 ... never reused. The batch lists changes in increasing `seq`.
- `previousSeq` (optional, AHMS-273): the `seq` of the same user's previous change on this computer, `0` for none. It must be from `0` to `seq - 1`. It orders the change within its author's own series (see Rules). Without it the computer has one series for everyone.
- `idempotencyKey`: a unique key the device makes up per change (at most 100 characters).
- `eventAt` is when it happened, `enteredAt` when the user entered it. Both reach the module's service and the audit row; the audit row's own `at` is when the server settled it.
- `enteredBy`: the id of the user who entered the change (at most 100 characters). Only that user can have it applied, so the permission check and the audit record name the author. Anyone else can only hand over its sealed copy, which is held.
- `sealed` (optional, AHMS-273): the entry as a [sealed copy](../modules/sync-device.md#recovery-key-ahms-273), `{ "keyId", "wrappedKey", "iv", "data" }`. The four strings together are at most `ahms.sync.max-sealed-copy-length` characters (65536), else the batch is `400 VALIDATION_FAILED`. See [Held changes](#held-changes-ahms-273).
- At most `ahms.sync.max-batch-size` changes per request (100). A device sends a longer queue in parts.

## Response (200)
`{ "deviceId", "ackedSeq", "results": [ { "seq", "status", "code", "entityId", "replayed" } ] }`

| status | meaning | device action |
|---|---|---|
| `APPLIED` | applied (or applied earlier: `replayed: true`) | done |
| `REJECTED` | refused, final; the same answer comes back if sent again. Codes: `VERSION_CONFLICT`, `STOCK_SHORTFALL`, `MONEY_CONFLICT` (both versions are kept for a person, [sync-conflicts](sync-conflicts.md)), a module's own code, `REFUSED_BY_REVIEW` (an administrator refused this held entry), `FORBIDDEN`, `UNKNOWN_CHANGE_TYPE`, `INVALID_TIME`, `IDEMPOTENCY_KEY_REUSED`, `SEQUENCE_ALREADY_USED` | move it to the conflict queue |
| `NOT_PROCESSED` | not tried: `SEQUENCE_GAP` (a number is missing), `EARLIER_CHANGE_STOPPED`, `CANNOT_OPEN` (the sealed copy cannot be used) or `WAITS_FOR_HELD_CHANGE` (it uses the temporary number of a held registration) | send again |
| `HELD` | the sealed copy is kept for review; nothing is applied. Not final | keep the entry; the author still uploads it readably when they can |
| `ERROR` | the server failed on it (`SERVER_ERROR`); the batch stops here | send again |

`ackedSeq` is the number up to which every change of the device is settled: it stops before a number a colleague has not uploaded yet, so it can be lower than a change just applied. **Resume** by sending every change that has no settled answer. Sending the whole batch again is also safe: settled changes answer with `replayed: true` and nothing is applied twice.

Malformed batches (empty, too long, numbers not increasing, repeated keys, blank fields, a NUL character in `deviceId`, `idempotencyKey`, `type` or `enteredBy`, a sealed copy over its size limit) get `400 VALIDATION_FAILED`. No sign-in gives `401`. A missing or wrong credential, a credential of another or revoked computer, or any change without `sealed` whose `enteredBy` is not the signed-in user gives `403`, and nothing in the batch is recorded.

## Rules
- **Ordered per author (AHMS-273):** with `previousSeq`, the server compares it with the highest `seq` it has settled for that user on that computer (0 if none), leaving out entries an administrator approved. `previousSeq` may also be the `seq` of one of the user's open or decided held changes above that number ([held changes](#held-changes-ahms-273)). Higher: `SEQUENCE_GAP`, one of the user's own changes is missing. Lower, or a `seq` that is not above that number or already belongs to another change: `SEQUENCE_ALREADY_USED` (for example a restored browser profile). Otherwise the change is applied, even while another user's lower numbers are still waiting.
- **Without `previousSeq`:** one series per computer: a change is applied only when its `seq` is the next one after `ackedSeq`.
- **Stop:** the batch stops at the first change that cannot be settled now (`SEQUENCE_GAP`, `ERROR`). A sealed copy that is held, refused or `CANNOT_OPEN` does not stop it: a later change that needs one of these is a `SEQUENCE_GAP` by its own `previousSeq`. A readable change that waits for a held registration (`HELD` or `WAITS_FOR_HELD_CHANGE`) does stop it, so nothing overtakes it.
- **Idempotent:** `sync.idempotency` keeps one row per `(device, key)` with a hash of the payload (never the payload: it can hold patient data). The same key with different content is `IDEMPOTENCY_KEY_REUSED`.
- **One transaction per change:** the module's work, the idempotency row, the device cursor (`sync.device_cursor`) and the audit row commit together. The cursor holds `ackedSeq`. Uploads from one device queue on the cursor row, so parallel uploads of the same batch apply each change once.
- **Module rules still apply:** every change type has a `SyncChangeHandler` bean owned by its module, which calls the module's own service. The sync layer checks the handler's `requiredPermission()` for the signed-in user; data scope, validation and audit are the module's. A module refusal throws `ChangeRejectedException(code)`; an `InvalidInputException` or `AccessDeniedException` from the module's service counts the same (codes `VALIDATION_FAILED`, `FORBIDDEN`). Its work is rolled back and the change is recorded as `REJECTED`. Any other exception is a server failure (`ERROR`): the batch stops and the change is sent again.
- **Temporary numbers:** before a handler runs, a payload value equal to a temporary number this device already got a permanent number for is replaced by it, and after an applied change commits each `PostUploadCheck` bean is called ([temp-numbers](temp-numbers.md)).
- **Time window:** `eventAt` and `enteredAt` must both be at or after `ahms.sync.earliest-time` (default `2000-01-01T00:00:00Z`; that instant itself is accepted) and no later than the server clock plus `ahms.sync.future-tolerance` (default 5 minutes). Otherwise the change is `REJECTED` with `INVALID_TIME` and the handler is not called. The window is checked before the change type and permission, so a change with an unknown type or a missing permission and a bad time is also `INVALID_TIME`. Times are ISO-8601 text (an offset such as `+05:30` is accepted). Text that cannot be read as a time (not ISO-8601, empty, or a year beyond about ±1,000,000,000) is refused for that change only: `REJECTED` with `INVALID_TIME`, and the changes behind it are still settled, so one bad time never stops a device's queue. Any JSON value that is not text (a number, true/false, an object or an array) is refused the same way. A missing time (`eventAt` or `enteredAt` absent or `null`) is still a malformed batch (`400`). The floor is technical (no change predates the system, reset clocks send nonsense, every accepted time is storable in PostgreSQL); how long a computer may stay offline is Q3 (AHMS-161) and may tighten it later.
- **Refused times are stored as NULL:** for an `INVALID_TIME` refusal, `sync.idempotency` keeps NULL for a time that cannot be read or is outside the window (it may be beyond what PostgreSQL stores, and storing it would fail the refusal and stop the device's queue); a time inside the window is stored. A CHECK (`idempotency_time_present_unless_invalid_time`, `V015`) allows NULL times only for `INVALID_TIME`. The audit row still carries both times as sent, as text cut to the first 100 characters, except that a NUL character is replaced with U+FFFD (AHMS-282).
- **Audit:** `SYNC_CHANGE_APPLIED` / `SYNC_CHANGE_REJECTED` rows carry the device, user, address, change type, `seq`, `eventAt` and `enteredAt` (references only).
- The endpoint is `@PublicEndpoint` for the architecture test only: it still needs a signed-in user, and the permission is per change type.

## Not done here
- **Device check (AHMS-155, AHMS-260):** the credential must be that of the active device named by `deviceId` ([modules/sync-device.md](../modules/sync-device.md)); the id is its short name, exactly as registered. The [pull API](sync-pull.md) makes the same check. Each processed batch from an active device marks its upload time, which clears the silence warning. The device API is off by default outside local and test (sign-in now exists, so it can be switched on); while it is off, no device can be registered there and uploads are refused. Binding a device to the signed-in user is not built (not in AHMS-155's criteria).
- **Handlers:** `patient.register`, `patient.update`, `opd.walk-in` ([M04-opd](../modules/M04-opd.md#offline-mode)), `pharmacy.prescription` ([prescriptions](prescriptions.md#offline-upload)), `treatment.session-start`, `treatment.session-end` ([therapy sessions](therapy-sessions.md#offline-upload)) and `ipd.bed-state` ([beds](beds.md#offline-upload)) exist; each module issue adds its own. `patient.update` takes `{ "pid", "details": { "version", "mobile", "email", "address", "cityCode", "patientType", "emergencyContact" } }`, where `version` is the one the computer edited. It needs `patient.create` and a full `patient.view`; an unknown PID is `NOT_FOUND`.
- Migration `V007` was the next free number on `dev` when this was merged; whoever merges second renumbers on rebase, as `docs/database.md` says.

## Held changes (AHMS-273)
An entry whose author cannot upload it is sent as a sealed copy and **held** until an administrator [approves or refuses](sync-conflicts.md#held-changes-ahms-273) it (on the **Clashes to review** screen) or the author uploads it.

**When a change is held.** It has `sealed`, and either `enteredBy` is not the signed-in user, or there is no `payload` (an author who cannot read their own entry, for example after forgetting the previous password). Then only `seq`, `idempotencyKey`, `enteredBy` and `sealed` are used; send nothing else. `type`, `payload`, `eventAt`, `enteredAt` and `previousSeq` come from the opened copy, and any sent beside it are ignored. An author's own change with `payload` is applied as usual and `sealed` is ignored, except for the dependency below.

**Sealed plaintext.** The UTF-8 bytes of a JSON object, encrypted as described under [recovery key](../modules/sync-device.md#recovery-key-ahms-273), bound to the computer's short name, `seq`, `idempotencyKey` and `enteredBy`:

```json
{ "type": "patient.register", "payload": { },
  "eventAt": "2026-12-18T08:00:00Z", "enteredAt": "2026-12-18T08:05:00Z", "previousSeq": 9 }
```
All five are required: `type` is non-blank text of at most 100 characters; `payload`, `eventAt` and `enteredAt` are not `null` and are exactly what a readable upload would send; `previousSeq` is a whole number from 0 to `seq - 1`, the author's previous number on the computer. It is in the copy so a colleague cannot skip one of the author's entries. Other fields are ignored.

**Answers.**
- Held: `HELD`. No `sync.idempotency` row and no payload is stored or audited; `sync.held_change` keeps the encrypted copy, and `SYNC_CHANGE_HELD` is audited under the sender (author, type, `seq` and times only). Permission, change type and time window are not judged yet; a time outside the window is stored as NULL.
- The copy cannot be used (recovery off, unknown key, another computer, number, key or author, changed data, or content that is not as above): `NOT_PROCESSED` `CANNOT_OPEN`, nothing recorded.
- The same copy sent again while held: `HELD`, `replayed: true`, no second row or audit. Sealing the entry again gives a different copy and another row, so a computer should seal an entry once.
- The author uploads it readably (same `seq` and key) while held: applied or refused as usual, as the author. Every open held row in the author's name under that key becomes `BY_AUTHOR` and its copy is cleared; rows in another name are not touched. The content is not compared with a copy.
- After it is settled: the stored answer, `replayed: true`. `entityId` is given only to the author. A readable resend is still compared with what was applied: other content under the same key is `IDEMPOTENCY_KEY_REUSED`, so an approved forged copy never answers for the real entry.
- After an administrator refused it: the same copy, any copy of the same content sealed later, and the author's readable upload of the same content (`seq`, `type`, `payload`), answer `REJECTED` `REFUSED_BY_REVIEW`, `replayed: true`. Readable content that differs from every refused copy is applied as usual, and so is the entry while another copy of it (same content), held before the refusal, is still open. A copy sealed later is not kept (no new row, no audit), and an open row with other content does not lift a refusal. Recognising the author's resend needs the key that sealed the refused copy.
- A copy that is itself still open while another copy under its key was approved answers `HELD`, not the approved result.
- A copy whose key is already settled for another `seq` or author: `IDEMPOTENCY_KEY_REUSED`.
- `ackedSeq` counts settled changes only, so it stops before a held one. A computer that sends no `previousSeq` therefore cannot pass a held change.

**A held change is unverified.** Anyone on a registered computer can seal an entry in another user's name, so a held row may let numbering continue but never keeps anything out:
- Several rows may share a `seq` or a key. A copy is refused (`SEQUENCE_ALREADY_USED`) only when the number is settled or by the `previousSeq` rule, never because a held row has it.
- For a new entry, `previousSeq` is accepted when it is the author's last settled `seq` (approved entries left out), or the `seq` of an open, approved or refused held change of that author above it. Higher than that and not held: `SEQUENCE_GAP`; lower than the last settled: `SEQUENCE_ALREADY_USED`. A held row never moves the series by itself, however high its number.
- An approval or refusal never moves the author's series, so an administrator may decide in any order: the author's lower, unsent entries still upload. A refused number is never settled, so `ackedSeq` stays before it.
- A readable upload ignores other rows when judging its number and key. The author's upload of an entry held in their name (same `seq` and key) applies even after later entries of theirs have settled, unless that `seq` itself is settled.

**Dependencies.** When a held change is a registration, its temporary number is stored (`SyncChangeHandler.ownTempNumber`), only when it is a patient number of that computer (`TMP-<computer>-<at least 4 digits>`), so an unverified copy cannot make ordinary values, walk-in tokens (`W-<computer>-001`) or receipt numbers wait. A later readable change from that computer whose payload equals that number is not given to its handler, which would refuse it for good: with `sealed` it is held too, otherwise the answer is `NOT_PROCESSED` `WAITS_FOR_HELD_CHANGE`. Either way the batch stops there. A number that already has its permanent number, that the change registers itself, or whose registration was already refused to the same author on that computer (it never gets one: `sync.idempotency.temp_number`) is not waited for, so the change reaches its handler. Another user's refusal does not end the wait.

## Upload policy
`GET /api/v1/sync/upload-policy` (any signed-in user; no permission key, no device credential) returns what a computer
needs to know about its waiting changes:

```json
{ "warnAfterHours": 4, "reviewAfterHours": 24,
  "recoveryKey": { "id": "9f2c41d07a5b3e6c8d1f0a2b4c6e8f10", "publicKey": "MIIBojANBgkq..." } }
```
- `warnAfterHours`: the setting `offline.upload_warning`; the computer warns after this.
- `reviewAfterHours`: the setting `offline.admin_alert`; how long another user's entry waits before a computer sends its copy for review (AHMS-273; the server holds a copy whenever it is sent).
- `recoveryKey`: the public key copies are sealed with, or `null` when the server has none. Format and rotation:
  [sync-device](../modules/sync-device.md#recovery-key-ahms-273).
