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
- `enteredBy`: the id of the user who entered the change. It must be the signed-in user, so the permission check and the audit record name the author.
- At most `ahms.sync.max-batch-size` changes per request (100). A device sends a longer queue in parts.

## Response (200)
`{ "deviceId", "ackedSeq", "results": [ { "seq", "status", "code", "entityId", "replayed" } ] }`

| status | meaning | device action |
|---|---|---|
| `APPLIED` | applied (or applied earlier: `replayed: true`) | done |
| `REJECTED` | refused, final; the same answer comes back if sent again. Codes: `VERSION_CONFLICT`, `STOCK_SHORTFALL`, `MONEY_CONFLICT` (both versions are kept for a person, [sync-conflicts](sync-conflicts.md)), a module's own code, `FORBIDDEN`, `UNKNOWN_CHANGE_TYPE`, `INVALID_TIME`, `IDEMPOTENCY_KEY_REUSED`, `SEQUENCE_ALREADY_USED` | move it to the conflict queue |
| `NOT_PROCESSED` | not tried: `SEQUENCE_GAP` (a number is missing) or `EARLIER_CHANGE_STOPPED` | send again |
| `ERROR` | the server failed on it (`SERVER_ERROR`); the batch stops here | send again |

`ackedSeq` is the number up to which every change of the device is settled: it stops before a number a colleague has not uploaded yet, so it can be lower than a change just applied. **Resume** by sending every change that has no settled answer. Sending the whole batch again is also safe: settled changes answer with `replayed: true` and nothing is applied twice.

Malformed batches (empty, too long, numbers not increasing, repeated keys, blank fields) get `400 VALIDATION_FAILED`. No sign-in gives `401`. A missing or wrong credential, a credential of another or revoked computer, or any change whose `enteredBy` is not the signed-in user gives `403`, and nothing in the batch is recorded.

## Rules
- **Ordered per author (AHMS-273):** with `previousSeq`, the server compares it with the highest `seq` it has settled for that user on that computer (0 if none). Higher: `SEQUENCE_GAP`, one of the user's own changes is missing. Lower, or a `seq` that is not above that number or already belongs to another change: `SEQUENCE_ALREADY_USED` (for example a restored browser profile). Otherwise the change is applied, even while another user's lower numbers are still waiting.
- **Without `previousSeq`:** one series per computer: a change is applied only when its `seq` is the next one after `ackedSeq`.
- **Stop:** the batch stops at the first change that cannot be settled now.
- **Idempotent:** `sync.idempotency` keeps one row per `(device, key)` with a hash of the payload (never the payload: it can hold patient data). The same key with different content is `IDEMPOTENCY_KEY_REUSED`.
- **One transaction per change:** the module's work, the idempotency row, the device cursor (`sync.device_cursor`) and the audit row commit together. The cursor holds `ackedSeq`. Uploads from one device queue on the cursor row, so parallel uploads of the same batch apply each change once.
- **Module rules still apply:** every change type has a `SyncChangeHandler` bean owned by its module, which calls the module's own service. The sync layer checks the handler's `requiredPermission()` for the signed-in user; data scope, validation and audit are the module's. A module refusal throws `ChangeRejectedException(code)`; an `InvalidInputException` or `AccessDeniedException` from the module's service counts the same (codes `VALIDATION_FAILED`, `FORBIDDEN`). Its work is rolled back and the change is recorded as `REJECTED`. Any other exception is a server failure (`ERROR`): the batch stops and the change is sent again.
- **Temporary numbers:** before a handler runs, a payload value equal to a temporary number this device already got a permanent number for is replaced by it, and after an applied change commits each `PostUploadCheck` bean is called ([temp-numbers](temp-numbers.md)).
- **Time window:** `eventAt` and `enteredAt` must both be at or after `ahms.sync.earliest-time` (default `2000-01-01T00:00:00Z`; that instant itself is accepted) and no later than the server clock plus `ahms.sync.future-tolerance` (default 5 minutes). Otherwise the change is `REJECTED` with `INVALID_TIME` and the handler is not called. The window is checked before the change type and permission, so a change with an unknown type or a missing permission and a bad time is also `INVALID_TIME`. Times are ISO-8601 text (an offset such as `+05:30` is accepted). Text that cannot be read as a time (not ISO-8601, empty, or a year beyond about ±1,000,000,000) is refused for that change only: `REJECTED` with `INVALID_TIME`, and the changes behind it are still settled, so one bad time never stops a device's queue. Any JSON value that is not text (a number, true/false, an object or an array) is refused the same way. A missing time (`eventAt` or `enteredAt` absent or `null`) is still a malformed batch (`400`). The floor is technical (no change predates the system, reset clocks send nonsense, every accepted time is storable in PostgreSQL); how long a computer may stay offline is Q3 (AHMS-161) and may tighten it later.
- **Refused times are stored as NULL:** for an `INVALID_TIME` refusal, `sync.idempotency` keeps NULL for a time that cannot be read or is outside the window (it may be beyond what PostgreSQL stores, and storing it would fail the refusal and stop the device's queue); a time inside the window is stored. A CHECK (`idempotency_time_present_unless_invalid_time`, `V015`) allows NULL times only for `INVALID_TIME`. The audit row still carries both times as sent, as text cut to the first 100 characters.
- **Audit:** `SYNC_CHANGE_APPLIED` / `SYNC_CHANGE_REJECTED` rows carry the device, user, address, change type, `seq`, `eventAt` and `enteredAt` (references only).
- The endpoint is `@PublicEndpoint` for the architecture test only: it still needs a signed-in user, and the permission is per change type.

## Not done here
- **Device check (AHMS-155, AHMS-260):** the credential must be that of the active device named by `deviceId` ([modules/sync-device.md](../modules/sync-device.md)); the id is its short name, exactly as registered. The [pull API](sync-pull.md) makes the same check. Each processed batch from an active device marks its upload time, which clears the silence warning. The device API is off by default outside local and test (sign-in now exists, so it can be switched on); while it is off, no device can be registered there and uploads are refused. Binding a device to the signed-in user is not built (not in AHMS-155's criteria).
- **Handlers:** `patient.register`, `patient.update` and `opd.walk-in` ([M04-opd](../modules/M04-opd.md#offline-mode)) exist; each module issue adds its own. `patient.update` takes `{ "pid", "details": { "version", "mobile", "email", "address", "cityCode", "patientType", "emergencyContact" } }`, where `version` is the one the computer edited. It needs `patient.create` and a full `patient.view`; an unknown PID is `NOT_FOUND`.
- Migration `V007` was the next free number on `dev` when this was merged; whoever merges second renumbers on rebase, as `docs/database.md` says.

## Upload policy
`GET /api/v1/sync/upload-policy` (any signed-in user; no permission key, no device credential) returns what a computer
needs to know about its waiting changes:

```json
{ "warnAfterHours": 4, "reviewAfterHours": 24,
  "recoveryKey": { "id": "9f2c41d07a5b3e6c8d1f0a2b4c6e8f10", "publicKey": "MIIBojANBgkq..." } }
```
- `warnAfterHours`: the setting `offline.upload_warning`; the computer warns after this.
- `reviewAfterHours`: the setting `offline.admin_alert`; how long an entry waits before a copy goes for review (AHMS-273, not used by computers yet).
- `recoveryKey`: the public key copies are sealed with, or `null` when the server has none. Format and rotation:
  [sync-device](../modules/sync-device.md#recovery-key-ahms-273).
