# Sync: device registry

- **Jira epic:** AHMS-3 (M02 · Offline & sync core); built in AHMS-155
- **Sprint(s):** S2
- **Owner:** M3

## Purpose
Every computer that can work offline is registered with a short name (`REC1`, `PH1`). Offline numbers and the
ward-main-computer rule depend on that identity ([PLAN] Q4, Q30). The registry also gives each computer a secret
credential the sync upload API uses to know who is calling, and lets an admin revoke a lost or retired computer.

## Screens
**This computer** (`/admin/this-computer`, `settings.edit`, needs a connection) registers the computer it is opened on and keeps the
result there (AHMS-156). It can be done once per browser profile. For the **main computer of a ward** tick that box and type the ward's **code** as the department: only
that computer may change the ward's beds without a connection (AHMS-79, [M11](M11-inpatient.md)). Offline work needs the app to be served over **HTTPS or from
`localhost`**: on plain HTTP, for example a LAN address, the browser offers no encryption or Web Locks and the screen refuses to set up.

The Sync screen (`/sync`, `sync.status.view`, AHMS-31) shows this computer's waiting and refused changes (the type of the
signed-in user's own only), its last upload and what the uploader is waiting for. It lists every computer with its last
upload and warning for a user with `settings.edit`. Registering and revoking have no screen there.

For every signed-in user the header shows `Online`, `Offline`, either with the number waiting, `Uploading`, or that upload
needs attention. A warning appears on every screen with that header (not sign-in or the full-screen queue display) once the oldest waiting change was saved `offline.upload_warning` hours
ago. The computer gets that number from `GET /api/v1/sync/upload-policy` (any signed-in user) and keeps it for offline use;
until it has been fetched once there is no warning.

## On the computer (`frontend/src/core/offline`)
| What | How |
|---|---|
| Database `ahms-offline` | IndexedDB stores `device`, `vaults`, `outbox`, `records`, `counters`; writes are `strict` |
| Keys | One AES-GCM data key per user, wrapped by a key from their password (PBKDF2-SHA-256, 600,000 rounds). Dropped at lock and sign-out |
| Saving | `useOfflineAction()`: queues what may run offline, calls the server directly otherwise, or says why it is blocked |
| Uploading | One uploader per computer, 25 entries at a time, with the author's own session only; each user's entries go in their own order, past another user's waiting ones |

Know before relying on it:
- Clearing the browser's data deletes waiting entries, and the computer must then be registered under a new name.
- One user's waiting entry holds up nobody else. It uploads when they sign in there (also a disabled user's). With a
  [recovery key](#recovery-key-ahms-273), whoever is signed in also sends its copy for approval after `offline.admin_alert`
  hours ([copies](#copies-on-computers-ahms-273)).
- A password changed elsewhere (an administrator's reset link, or the user's own change on another computer) needs the previous one once. A change made
  on this computer moves the store at once.
- After a password change, offline sign-in needs the **previous** password until the previous-password prompt has been completed online. If it
  was forgotten while entries are waiting, they can hand those over for approval (below) and then work offline again. Where
  that is refused, that user cannot sign in offline on that computer.
- **A forgotten previous password** with entries waiting: the user can send their copies for an administrator's approval,
  after which they cannot be read there again. It is refused without a recovery key or a usable copy of every waiting
  entry; those entries then stay `PENDING` and unreadable ([copies](#copies-on-computers-ahms-273)).
- Encryption protects a copied profile or disk only as far as the password is hard to guess. It does not protect an unlocked screen.
- A user must have signed in online once on a computer before they can sign in there without the server
  ([sign-in API](../api/auth.md#signing-in-without-the-server)).

**Opening the app without a connection (AHMS-156).** Production builds register a Service Worker (`frontend/src/sw`). The build writes `sw.js`
with the list of its files (not the `.eot`, `.ttf` and `.woff` fonts); it answers page loads and those files from its cache and never touches
`/api`. A web manifest makes the app installable; the icon is a plain placeholder until the hospital's logo is supplied.
- A new version takes over only when **every** AHMS tab and window is closed. Until then the computer runs the old one.
- The web server must answer `index.html` and `sw.js` with `Cache-Control: no-cache`, and serve `index.html` for unknown paths. There is no web
  server configuration in the repository yet (`infra/nginx/` is empty).
- It needs HTTPS or `localhost`, and one online visit first. The dev server does not register it.

## Recovery key (AHMS-273)
Waiting entries whose author cannot upload them will be recovered through an administrator's review. This part is the
server's key, the policy that hands out its public half, [holding](../api/sync-upload.md#held-changes-ahms-273) a copy
that is uploaded, and an administrator's [approval or refusal](../api/sync-conflicts.md#held-changes-ahms-273), made in the
**Waiting for approval** panel of `/sync/clashes`. [Computers](#copies-on-computers-ahms-273) make the copies and send them.

| Setting (environment) | What it holds |
|---|---|
| `OFFLINE_RECOVERY_KEY` | The current private key: RSA 3072, base64 PKCS#8, one line. Seals (through its public key) and opens. Blank: recovery is off |
| `OFFLINE_RECOVERY_OLD_KEYS` | Earlier keys, comma-separated. Only open |

- `scripts/setup` generates the key into `.env` once. On a server, make one and set it in the environment:
  `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 | sed '/^-----/d' | tr -d '\r\n'`
- A malformed key stops the start; the message names the setting, never the key. The device API on without a key logs a warning.
- **Back the key up, apart from the database.** Held copies are useless without it, and a backup holding both protects nothing.
- **Changing it:** move the old value to `OFFLINE_RECOVERY_OLD_KEYS`, set a new `OFFLINE_RECOVERY_KEY`, restart. Computers get
  the new public key with their next upload policy. Keep an old key while any copy sealed with it may still arrive or wait
  for review: a computer can be offline for a long time.
- Blanking or deleting the key before a handed-over copy is sent leaves that author's later entries on that computer
  blocked until the key is restored.
- `GET /api/v1/sync/upload-policy` returns `{ "warnAfterHours", "reviewAfterHours", "recoveryKey": { "id", "publicKey" } }`,
  `recoveryKey` being `null` without a key. `reviewAfterHours` is `offline.admin_alert`. `publicKey` is base64 SPKI;
  `id` is the first 16 bytes of its SHA-256, in hex.

**Sealed copy** (`sync/SealedCopy.java`): `{ "keyId", "wrappedKey", "iv", "data" }`, the last three in standard base64.
- `data`: the entry encrypted with AES-256-GCM under a new random key per entry, 128 bit tag appended (as Web Crypto returns it).
- `iv`: 12 random bytes.
- `wrappedKey`: the 32 raw bytes of that key, encrypted with RSA-OAEP (hash SHA-256, MGF1 SHA-256, no label).
- Additional authenticated data: five fields in this order, each written as its UTF-8 byte length (4 bytes, big-endian) then
  its UTF-8 bytes: `ahms.offline-copy.v1`, the computer's short name, `seq` in decimal (no sign or leading zeros), the
  idempotency key, the author's user id (`enteredBy` of the upload). Text must be well-formed Unicode.

## Copies on computers (AHMS-273)
How the app (`frontend/src/core/offline`) uses the key. With no key in the upload policy no copy is made or sent.

- **Made once**, when the entry is saved, from the payload text as stored. It is kept beside the encrypted entry, and the
  same copy is sent every time. An entry saved without one (before this feature, or before the computer had the key) gets
  one the next time its author's store is open. A copy that cannot be made never stops the save.
- **Sent for another user** when the entry has waited `offline.admin_alert` hours and whoever is signed in can reach the
  server: only the number, key, author and copy, one entry to a request, oldest first for each author. A held copy is sent
  again at every upload, to learn what was decided. `HELD` is not final: the entry stays.
- **Sent by the author** who has forgotten the previous password: **I have forgotten it** then asks a second time, makes
  a new store and hands the waiting entries over (**Send them for approval**). It is refused, as before, while an entry
  has no copy, the server has no key, or the server could not open one.
- **The author still uploads normally** when they can read the entry. An entry approved while someone else was signed in
  is sent readably once more when its author is back, to get the record's number.
- **An entry is changed only by the server's answer.** `APPLIED` and `REJECTED` settle it; `HELD`, `CANNOT_OPEN`,
  `SEQUENCE_GAP`, `SEQUENCE_ALREADY_USED`, `IDEMPOTENCY_KEY_REUSED`, errors and no answer keep it. No entry is deleted.
- **Key changes:** a copy stays sealed with the key it was made with, so keep old keys (above). It is made again only
  when the server answered `CANNOT_OPEN`, the computer has another key since, and its author's store is open.
- **Limit:** the public key is kept readable on the computer. Someone who can change the browser's data there could put
  their own key in its place and read copies made afterwards; someone who can do that can also change the app.

## API group
`/api/v1/devices`, all endpoints need `settings.edit`:
- `POST /` body `{ "shortName", "department", "wardMain" }` returns `201` with `{ "device": {...}, "credential": "..." }`.
  **The credential is shown only in this response**; the client stores it encrypted (AHMS-156). The upload and pull APIs require it in the `X-Device-Credential` header (AHMS-260, AHMS-273).
  `shortName` is 1 to 20 characters of `A-Z0-9` starting with a letter; `department` is 1 to 50 characters.
  `400 VALIDATION_FAILED` for bad input; `409 CONFLICT` when the name was ever used, or the department already has an
  active ward main computer.
- `GET /` every device (revoked ones too) by short name, each with `status`, `lastUploadAt` and `warning`
  (`NONE`, `WARNING`, `ALERT`). Never returns the credential or its hash.
- `POST /{id}/revoke` returns `204`; `404` unknown, `409` already revoked. The credential stops working at once.

**Switch.** The controller exists only when `ahms.sync.device.api.enabled=true` (default `false`; `true` in the `local`
and `test` profiles), the same as the audit viewer API. Sign-in now exists (AHMS-123), so a deployment may turn it on.

**For other modules (Java).** `DeviceService` is the `DeviceRegistry` bean: `accepts(shortName, credential)` is what
the sync upload and pull APIs check before answering, and
`recordUpload(shortName)` runs after each accepted batch and clears the warnings. `authenticate(credential)` returns the
active device that owns a credential. Binding a device to the signed-in user is not part of
AHMS-155's criteria and is not built.

## Entities
`sync.device` (migration `V009__sync_device.sql`): `id`, `short_name` (unique), `department`, `is_ward_main`,
`status` (`ACTIVE`, `REVOKED`), `credential_hash`, `registered_by`, `registered_at`, `revoked_by`, `revoked_at`,
`last_upload_at`. See [database.md](../database.md).

## Rules
- The credential is 256 random bits, base64url. Only its SHA-256 is stored, so a database read does not reveal it.
- Rows are never deleted. A revoked device keeps its name, so old offline records stay unambiguous.
- At most one **active** ward main computer per department (the single-writer rule, Q30 default: the nurses' station
  computer). Revoke it to appoint another.
- A device silent for `offline.upload_warning` hours shows `WARNING`; for `offline.admin_alert` hours, `ALERT`. If the
  warning time is not below the alert time, only the alert shows. A device that never uploaded counts from its
  registration time; revoked devices show no warning.
- Registration and revocation are audited (`DEVICE_REGISTERED`, `DEVICE_REVOKED`), never with the credential.

## Settings used
`offline.upload_warning` (hours, seeded 4) and `offline.admin_alert` (hours, seeded 24), read each time the list is
requested, so a change applies without a restart. The upload policy reads both too.

## Offline mode
Registration and revocation need a connection. A computer keeps working offline with its stored credential; a
revoked credential is refused at the next upload.

## Charges emitted
None.

## Permissions
`settings.edit` for all endpoints (no new permission key).

## Open decisions
Q30 (which computer is the ward main) has a standard default, not yet approved (AHMS-223). `department` is free text
until reference data (AHMS-152) provides departments and wards.
