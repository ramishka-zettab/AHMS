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
result there (AHMS-156). It can be done once per browser profile. Offline work needs the app to be served over **HTTPS or from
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
| Uploading | One uploader per computer, 25 entries at a time, with the author's own session only; it stops at another user's entry and waits for them |

Know before relying on it:
- Clearing the browser's data deletes waiting entries, and the computer must then be registered under a new name.
- One user's waiting entry holds up that computer's queue until they sign in there (also a disabled user's). AHMS-260 changes this.
- A password changed elsewhere (an administrator's reset link) needs the previous one once.
- After a password change, offline sign-in needs the **previous** password until the previous-password prompt has been completed online. If it
  was forgotten while entries are waiting, that user cannot sign in offline on that computer at all.
- **A forgotten previous password with entries waiting stops uploading from that computer for good.** Those entries stay `PENDING` and
  unreadable, and because upload is in order, nothing queued after them there, by anyone, is ever uploaded. The only way out today is to clear
  the browser's data, which deletes **everyone's** waiting entries on it, and to register it again under a new name. Recovery belongs to AHMS-260.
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

## API group
`/api/v1/devices`, all endpoints need `settings.edit`:
- `POST /` body `{ "shortName", "department", "wardMain" }` returns `201` with `{ "device": {...}, "credential": "..." }`.
  **The credential is shown only in this response**; the client stores it encrypted (AHMS-156). The upload API requires it in the `X-Device-Credential` header (AHMS-260).
  `shortName` is 1 to 20 characters of `A-Z0-9` starting with a letter; `department` is 1 to 50 characters.
  `400 VALIDATION_FAILED` for bad input; `409 CONFLICT` when the name was ever used, or the department already has an
  active ward main computer.
- `GET /` every device (revoked ones too) by short name, each with `status`, `lastUploadAt` and `warning`
  (`NONE`, `WARNING`, `ALERT`). Never returns the credential or its hash.
- `POST /{id}/revoke` returns `204`; `404` unknown, `409` already revoked. The credential stops working at once.

**Switch.** The controller exists only when `ahms.sync.device.api.enabled=true` (default `false`; `true` in the `local`
and `test` profiles), the same as the audit viewer API. Sign-in now exists (AHMS-123), so a deployment may turn it on.

**For other modules (Java).** `DeviceService` is the `DeviceRegistry` bean: `isActive(shortName)` is what the sync
upload API (AHMS-157) checks before accepting a batch, and `recordUpload(shortName)` runs after each accepted batch and
clears the warnings. `authenticate(credential)` returns the active device that owns a credential (the upload API does
not use it yet; it identifies the caller by user and short name). Binding a device to the signed-in user is not part of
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
requested, so a change applies without a restart.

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
